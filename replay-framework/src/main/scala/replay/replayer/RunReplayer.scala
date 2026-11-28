package replay.replayer

import com.google.inject.Inject
import io.circe.Json
import java.util.concurrent.TimeoutException
import replay.adapter.ReplayAdapter
import replay.compare.CallComparer
import replay.compare.DifferenceRenderer
import replay.compare.JsonDiffer
import replay.compare.RawDifference
import replay.compare.RuleEngine
import replay.compare.VerdictDecider
import replay.config.ReplaySettings
import replay.model.DifferenceKind
import replay.model.DifferenceScope
import replay.model.Reason
import replay.model.ReasonKind
import replay.model.RecordedRun
import replay.model.ReplayError
import replay.model.RunResult
import replay.model.Verdict
import replay.recording.CallLedger
import replay.wiring.EngineWiring
import replay.wiring.TaskRun
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.concurrent.duration.DurationLong
import scala.util.Failure
import scala.util.Success

// Replays one recorded run through the new path and decides its verdict. See docs/2-architecture.md, section 2.6.
// One instance belongs to one worker and replays one run at a time.
class RunReplayer @Inject() (
    replayAdapter: ReplayAdapter,
    replaySettings: ReplaySettings,
    productionWiring: ProductionWiring,
    engineWiring: EngineWiring,
    jsonDiffer: JsonDiffer,
    callComparer: CallComparer,
    ruleEngine: RuleEngine,
    verdictDecider: VerdictDecider,
    differenceRenderer: DifferenceRenderer
)(implicit executionContext: ExecutionContext) {

  private var wiring: Either[ReplayError, ReplayWiring] =
    Left(ReplayError.Fatal("the production wiring was not prepared"))

  def prepare(): Either[ReplayError, Unit] =
    productionWiring.build().map(built => wiring = Right(built))

  def replay(run: RecordedRun): RunResult = {
    val started = System.nanoTime()
    val result = readState(run).fold(identity, state => execute(run = run, state = state))
    result.copy(micros = (System.nanoTime() - started) / 1000)
  }

  private def readState(run: RecordedRun): Either[RunResult, replayAdapter.State] =
    for {
      _ <-
        replayAdapter.outOfScope(run).map(text => couldnt(run = run, kind = ReasonKind.OutOfScope, detail = text))
          .toLeft(())
      _ <- unknownStateIds(run).map(text => couldnt(run = run, kind = ReasonKind.OutOfScope, detail = text)).toLeft(())
      _ <- missingRows(run).map(text => couldnt(run = run, kind = ReasonKind.MissingData, detail = text)).toLeft(())
      state <-
        replayAdapter.stateCodec.decode(run).left.map(text =>
          couldnt(run = run, kind = ReasonKind.BadInput, detail = text)
        )
    } yield state

  private def unknownStateIds(run: RecordedRun): Option[String] =
    run.items.map(_.stateId).distinct.filterNot(replayAdapter.dataConfig.knownStateIds).sorted.headOption
      .map(stateId => s"unknown state id $stateId")

  private def missingRows(run: RecordedRun): Option[String] =
    if (run.items.isEmpty) Some("no task rows")
    else if (run.items.exists(_.input.isEmpty)) Some("INPUT row missing")
    else if (run.items.exists(_.output.isEmpty)) Some("OUTPUT row missing")
    else None

  private def execute(run: RecordedRun, state: replayAdapter.State): RunResult = wiring match {
    case Left(problem) => couldnt(run = run, kind = ReasonKind.UnitFailed, detail = problem.message)
    case Right(current) =>
      current.recording.begin(run = run, context = replayAdapter.requestContext(run))
      val task = engineWiring.runTask(injector = current.injector, path = replayAdapter.taskPath, state = state)
      waitFor(task) match {
        case RunReplayer.TimedOut => timedOut(run = run, current = current)
        case RunReplayer.Interrupted => interrupted(run = run, current = current)
        case RunReplayer.Ended =>
          val lastCall = current.recording.lastCall.fold("no downstream call")(_.label)
          val ledger = current.recording.end()
          task.value match {
            case Some(Success(taskRun)) => compare(run = run, taskRun = taskRun, ledger = ledger)
            case Some(Failure(error)) =>
              failed(run = run, ledger = ledger, error = s"${error.getClass.getSimpleName} after $lastCall")
            case None => couldnt(run = run, kind = ReasonKind.UnitFailed, detail = s"no result after $lastCall")
          }
      }
  }

  private def waitFor(task: Future[_]): RunReplayer.Waited =
    try {
      Await.ready(task, replaySettings.runTimeLimitMs.millis)
      RunReplayer.Ended
    } catch {
      case _: TimeoutException => RunReplayer.TimedOut
      case _: InterruptedException => RunReplayer.Interrupted
    }

  // N6. The handler may still be running, so its recording is dropped and a fresh object graph is built:
  // a late call from the timed-out run can then never consume the recorded calls of the next run.
  // When the graph cannot be built again, the reason is kept: every later run reports it.
  private def timedOut(run: RecordedRun, current: ReplayWiring): RunResult = {
    val lastCall = current.recording.lastCall.fold("no downstream call")(_.label)
    current.recording.end()
    wiring = productionWiring.build()
    couldnt(run = run, kind = ReasonKind.Timeout, detail = s"after $lastCall")
  }

  // The worker is being stopped. The recording is closed, and the thread stays interrupted so that the worker ends.
  private def interrupted(run: RecordedRun, current: ReplayWiring): RunResult = {
    val lastCall = current.recording.lastCall.fold("no downstream call")(_.label)
    current.recording.end()
    Thread.currentThread().interrupt()
    couldnt(run = run, kind = ReasonKind.UnitFailed, detail = s"interrupted after $lastCall")
  }

  private def failed(run: RecordedRun, ledger: CallLedger, error: String): RunResult = {
    val unrecorded = ledger.unrecorded.map(_.label).distinct.sorted
    val reason =
      if (unrecorded.nonEmpty)
        Reason(kind = ReasonKind.UnrecordedCall, detail = s"call ${unrecorded.mkString(", ")} unrecorded")
      else Reason(kind = ReasonKind.NewPathError, detail = error)
    emptyResult(run).copy(verdict = Verdict.Mismatch, reason = reason)
  }

  private def compare(run: RecordedRun, taskRun: TaskRun[replayAdapter.State], ledger: CallLedger): RunResult = {
    val replayed = replayAdapter.stateCodec.encode(taskRun.state)
    val stateDifferences = run.items.flatMap { item =>
      stateDifference(recorded = item.output, replayed = replayed.get(item.workItemId))
    }
    val outcome = ruleEngine.judge(stateDifferences ++ callComparer.compare(run = run, ledger = ledger))
    val (verdict, reason) = verdictDecider.decide(outcome.differences)
    RunResult(
      runId = run.runId,
      verdict = verdict,
      reason = reason,
      differences = outcome.differences.take(replaySettings.maxDifferencesPerRun).map(differenceRenderer.render),
      ruleHits = outcome.hits.distinct,
      proposedRuleHits = outcome.proposedHits.distinct,
      outcome = Some(taskRun.outcome),
      micros = 0L
    )
  }

  private def stateDifference(recorded: Option[Json], replayed: Option[Json]): Vector[RawDifference] =
    (recorded, replayed) match {
      case (Some(left), Some(right)) =>
        jsonDiffer.diff(recorded = left, replayed = right).map { found =>
          RawDifference(
            scope = DifferenceScope.State,
            call = None,
            segments = found.path,
            kind = found.kind,
            recorded = found.recorded,
            replayed = found.replayed
          )
        }
      case (Some(left), None) =>
        Vector(
          RawDifference(
            scope = DifferenceScope.State,
            call = None,
            segments = Vector.empty,
            kind = DifferenceKind.MissingInReplay,
            recorded = Some(left),
            replayed = None
          )
        )
      case _ => Vector.empty
    }

  private def couldnt(run: RecordedRun, kind: ReasonKind, detail: String): RunResult =
    emptyResult(run).copy(verdict = Verdict.CouldntReplay, reason = Reason(kind = kind, detail = detail))

  private def emptyResult(run: RecordedRun): RunResult =
    RunResult(
      runId = run.runId,
      verdict = Verdict.Match,
      reason = Reason.none,
      differences = Vector.empty,
      ruleHits = Vector.empty,
      proposedRuleHits = Vector.empty,
      outcome = None,
      micros = 0L
    )
}

object RunReplayer {
  private sealed trait Waited
  private case object Ended extends Waited
  private case object TimedOut extends Waited
  private case object Interrupted extends Waited
}

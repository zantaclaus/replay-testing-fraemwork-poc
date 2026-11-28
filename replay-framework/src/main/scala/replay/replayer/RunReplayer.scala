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
import scala.concurrent.duration.DurationLong
import scala.util.Failure
import scala.util.Success
import scala.util.Try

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

  private var wiring: Option[ReplayWiring] = None

  def prepare(): Either[ReplayError, Unit] =
    productionWiring.build().map(built => wiring = Some(built))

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
    case None => couldnt(run = run, kind = ReasonKind.UnitFailed, detail = "the production wiring was not prepared")
    case Some(current) =>
      current.recording.begin(run = run, context = replayAdapter.requestContext(run))
      val task = engineWiring.runTask(injector = current.injector, path = replayAdapter.taskPath, state = state)
      Try(Await.ready(task, replaySettings.runTimeLimitMs.millis)) match {
        case Failure(_: TimeoutException) => timedOut(run = run, current = current)
        case _ =>
          val lastCall = current.recording.lastCall.fold("no downstream call")(_.label)
          val ledger = current.recording.end()
          task.value match {
            case Some(Success(taskRun)) => compare(run = run, taskRun = taskRun, ledger = ledger)
            case Some(Failure(error)) =>
              failed(run = run, ledger = ledger, error = s"${error.getClass.getSimpleName} after $lastCall")
            case None => failed(run = run, ledger = ledger, error = s"interrupted after $lastCall")
          }
      }
  }

  // N6. The handler may still be running, so its recording is dropped and a fresh object graph is built:
  // a late call from the timed-out run can then never consume the recorded calls of the next run.
  private def timedOut(run: RecordedRun, current: ReplayWiring): RunResult = {
    val lastCall = current.recording.lastCall.fold("no downstream call")(_.label)
    current.recording.end()
    wiring = productionWiring.build().toOption
    couldnt(run = run, kind = ReasonKind.Timeout, detail = s"after $lastCall")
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

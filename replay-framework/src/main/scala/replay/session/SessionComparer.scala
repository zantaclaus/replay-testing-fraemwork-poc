package replay.session

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec
import replay.model.HourId
import replay.model.ReplayError
import replay.model.RunResult
import replay.model.Verdict

final case class RunChange(
    kind: String,
    hour: String,
    runId: String,
    before: String,
    after: String
)

// What moved between two sessions over the same recorded runs, for example before and after a fix.
final case class SessionComparison(
    base: String,
    head: String,
    inBoth: Long,
    same: Long,
    fixed: Long,
    broken: Long,
    moved: Long,
    onlyInBase: Long,
    onlyInHead: Long,
    examples: Vector[RunChange]
)

object SessionComparison {
  val Fixed = "fixed"
  val Broken = "broken"
  val Moved = "moved"

  implicit val changeCodec: Codec[RunChange] = deriveCodec
  implicit val codec: Codec[SessionComparison] = deriveCodec
}

// R9: compares the results of two sessions, one hour at a time so that memory stays bounded.
@Singleton
class SessionComparer @Inject() (resultsReader: ResultsReader) {

  private val MaxExamplesPerKind = 20

  def compare(base: SessionState, head: SessionState): Either[ReplayError, SessionComparison] = {
    val empty = SessionComparison(
      base = base.session,
      head = head.session,
      inBoth = 0,
      same = 0,
      fixed = 0,
      broken = 0,
      moved = 0,
      onlyInBase = 0,
      onlyInHead = 0,
      examples = Vector.empty
    )
    (base.hours ++ head.hours).distinct.sorted.foldLeft[Either[ReplayError, SessionComparison]](Right(empty)) {
      (compared, key) =>
        for {
          total <- compared
          hour <- HourId.parse(key).left.map(ReplayError.Fatal(_))
          before <- results(session = base.session, hour = hour)
          after <- results(session = head.session, hour = hour)
        } yield add(total = total, hour = key, before = before, after = after)
    }
  }

  // An hour that one session did not replay simply has no runs on that side.
  private def results(session: String, hour: HourId): Either[ReplayError, Map[String, RunResult]] =
    if (resultsReader.exists(session = session, hour = hour))
      resultsReader.read(session = session, hour = hour).map(_.map(result => result.runId -> result).toMap)
    else Right(Map.empty)

  private def add(
      total: SessionComparison,
      hour: String,
      before: Map[String, RunResult],
      after: Map[String, RunResult]
  ): SessionComparison = {
    val changes = before.keySet.intersect(after.keySet).toVector.sorted.flatMap { runId =>
      kindOf(before = before(runId), after = after(runId)).map { kind =>
        RunChange(
          kind = kind,
          hour = hour,
          runId = runId,
          before = describe(before(runId)),
          after = describe(after(runId))
        )
      }
    }
    val inBoth = before.keySet.intersect(after.keySet).size
    val examples = Vector(SessionComparison.Fixed, SessionComparison.Broken, SessionComparison.Moved).flatMap { kind =>
      (total.examples ++ changes).filter(_.kind == kind).take(MaxExamplesPerKind)
    }
    total.copy(
      inBoth = total.inBoth + inBoth,
      same = total.same + inBoth - changes.size,
      fixed = total.fixed + changes.count(_.kind == SessionComparison.Fixed),
      broken = total.broken + changes.count(_.kind == SessionComparison.Broken),
      moved = total.moved + changes.count(_.kind == SessionComparison.Moved),
      onlyInBase = total.onlyInBase + before.keySet.diff(after.keySet).size,
      onlyInHead = total.onlyInHead + after.keySet.diff(before.keySet).size,
      examples = examples
    )
  }

  private def kindOf(before: RunResult, after: RunResult): Option[String] =
    if (before.verdict == after.verdict && before.reason == after.reason) None
    else if (after.verdict == Verdict.Match) Some(SessionComparison.Fixed)
    else if (before.verdict == Verdict.Match) Some(SessionComparison.Broken)
    else Some(SessionComparison.Moved)

  private def describe(result: RunResult): String =
    if (result.reason.detail.isEmpty) result.verdict.title else s"${result.verdict.title}: ${result.reason.detail}"
}

package replay.model

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec

final case class RunRef(
    hour: String,
    runId: String
)

// All runs of one hour that share a verdict and a reason.
final case class GroupSummary(
    verdict: Verdict,
    reasonKind: ReasonKind,
    reason: String,
    runs: Long,
    examples: Vector[RunRef],
    differences: Vector[Difference]
) {
  def key: String = s"${verdict.name}|${reasonKind.name}|$reason"
}

// What one replay worker reports about its hour: unit.json, written last.
final case class UnitSummary(
    hour: String,
    done: Boolean,
    failure: Option[String],
    runs: Long,
    verdicts: Map[String, Long],
    groups: Vector[GroupSummary],
    ruleHits: Map[String, Long],
    proposedRuleHits: Map[String, Long],
    replayMs: Long,
    slowestRunMicros: Long,
    peakHeapMb: Long
)

object UnitSummary {
  import RunResult.differenceCodec

  implicit val runRefCodec: Codec[RunRef] = deriveCodec
  implicit val groupCodec: Codec[GroupSummary] = deriveCodec
  implicit val codec: Codec[UnitSummary] = deriveCodec

  // R12: an hour whose worker failed still appears in the report, with every run counted as "couldn't replay".
  def failed(hour: HourId, reason: String, expectedRuns: Long): UnitSummary =
    UnitSummary(
      hour = hour.key,
      done = false,
      failure = Some(reason),
      runs = expectedRuns,
      verdicts = Map(Verdict.CouldntReplay.name -> expectedRuns),
      groups = Vector(
        GroupSummary(
          verdict = Verdict.CouldntReplay,
          reasonKind = ReasonKind.UnitFailed,
          reason = reason,
          runs = expectedRuns,
          examples = Vector.empty,
          differences = Vector.empty
        )
      ),
      ruleHits = Map.empty,
      proposedRuleHits = Map.empty,
      replayMs = 0L,
      slowestRunMicros = 0L,
      peakHeapMb = 0L
    )
}

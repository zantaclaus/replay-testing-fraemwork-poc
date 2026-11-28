package replay.model

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec

// The result of replaying one recorded run: one line of results.jsonl.gz.
final case class RunResult(
    runId: String,
    verdict: Verdict,
    reason: Reason,
    differences: Vector[Difference],
    ruleHits: Vector[String],
    proposedRuleHits: Vector[String],
    outcome: Option[String],
    micros: Long
)

object RunResult {
  implicit val reasonCodec: Codec[Reason] = deriveCodec
  implicit val differenceCodec: Codec[Difference] = deriveCodec
  implicit val codec: Codec[RunResult] = deriveCodec
}

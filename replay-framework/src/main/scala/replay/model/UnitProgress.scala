package replay.model

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec

// R16: what a worker JVM reports about its step while it runs. It is the content of <step>-progress.json.
// S2: counts, an hour key and fixed words only. There is no field for free text.
final case class UnitProgress(
    step: String,
    hour: String,
    pid: Long,
    at: Long,
    phase: String,
    runsTotal: Long,
    runsDone: Long,
    bytesDone: Long,
    rows: Long,
    bytes: Long
)

object UnitProgress {
  val Starting = "starting"
  val Pulling = "pulling"
  val Replaying = "replaying"
  val Finishing = "finishing"

  implicit val codec: Codec[UnitProgress] = deriveCodec
}

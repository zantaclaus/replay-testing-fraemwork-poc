package replay.session

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec

// session.json: what a session was asked to do and which code it ran. Resume reads it back (R11).
final case class SessionState(
    schemaVersion: Int,
    session: String,
    agent: String,
    hours: Vector[String],
    fingerprint: String,
    options: Map[String, String],
    startedAt: String
)

object SessionState {
  val SchemaVersion = 1

  implicit val codec: Codec[SessionState] = deriveCodec
}

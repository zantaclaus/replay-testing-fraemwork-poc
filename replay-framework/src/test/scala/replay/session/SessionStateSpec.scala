package replay.session

import io.circe.jawn.decode
import io.circe.literal.JsonStringContext
import io.circe.syntax.EncoderOps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class SessionStateSpec extends AnyWordSpec with Matchers {

  private val state = SessionState(
    schemaVersion = SessionState.SchemaVersion,
    session = "20261128-070000-1a2b",
    agent = "fixture",
    hours = Vector("2026112807", "2026112808"),
    fingerprint = "9f2c41d07be3",
    options = Map("agent" -> "fixture", "from" -> "2026112807", "to" -> "2026112809"),
    startedAt = "2026-11-28T09:15:30.123"
  )

  "SessionState" should {
    "be written as the session.json of its session" in {
      state.asJson shouldBe json"""{
        "schemaVersion": 1,
        "session": "20261128-070000-1a2b",
        "agent": "fixture",
        "hours": ["2026112807", "2026112808"],
        "fingerprint": "9f2c41d07be3",
        "options": {"agent": "fixture", "from": "2026112807", "to": "2026112809"},
        "startedAt": "2026-11-28T09:15:30.123"
      }"""
    }

    "be read back from what it writes" in {
      decode[SessionState](state.asJson.spaces2) shouldBe Right(state)
    }

    "fail to read a file without a fingerprint, and say where" in {
      val written = state.asJson.mapObject(_.remove("fingerprint"))

      written.as[SessionState].left.map(_.getMessage) shouldBe
        Left("DecodingFailure at .fingerprint: Missing required field")
    }
  }
}

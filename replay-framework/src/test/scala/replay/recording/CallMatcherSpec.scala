package replay.recording

import io.circe.Json
import io.circe.literal.JsonStringContext
import java.time.Instant
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.model.CallName
import replay.model.RecordedCall

class CallMatcherSpec extends AnyWordSpec with Matchers {

  private val matcher = new CallMatcher(TestSettings.load())
  private val reserve = CallName(dependency = "quota", method = "reserve")

  private def recorded(method: String, request: Json): RecordedCall =
    RecordedCall(
      dependency = "quota",
      method = method,
      createdAt = Instant.EPOCH,
      request = request,
      response = None,
      error = None
    )

  private val calls = Vector(
    recorded("release", json"""{"units": 5}"""),
    recorded("reserve", json"""{"units": 5, "account": "***"}"""),
    recorded("reserve", json"""{"units": 9, "account": "***"}""")
  )

  "CallMatcher" should {
    "pick the first unused call with the same dependency, method and request" in {
      matcher.find(
        recorded = calls,
        used = Set.empty,
        name = reserve,
        request = json"""{"units": 9, "account": "a-1"}"""
      ) shouldBe
        CallMatch.Exact(2)
    }

    "treat a value that was masked at the source as matching anything" in {
      matcher.find(
        recorded = calls,
        used = Set.empty,
        name = reserve,
        request = json"""{"account": "anything", "units": 5}"""
      ) shouldBe
        CallMatch.Exact(1)
    }

    "fall back to the first unused call with the same keys when no request is equal" in {
      matcher.find(
        recorded = calls,
        used = Set(1),
        name = reserve,
        request = json"""{"units": 7, "account": "a-1"}"""
      ) shouldBe
        CallMatch.SameShape(2)
    }

    "never reuse a call, and never answer from another method" in {
      matcher.find(
        recorded = calls,
        used = Set(1, 2),
        name = reserve,
        request = json"""{"units": 5, "account": "a-1"}"""
      ) shouldBe
        CallMatch.NoMatch
      matcher.find(
        recorded = calls,
        used = Set.empty,
        name = reserve,
        request = json"""{"units": 5}"""
      ) shouldBe CallMatch.NoMatch
    }
  }
}

package replay.compare

import io.circe.Json
import io.circe.literal.JsonStringContext
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.DifferenceKind

class JsonDifferSpec extends AnyWordSpec with Matchers {

  private val differ = new JsonDiffer

  "JsonDiffer" should {
    "find no difference when only key order and number formatting differ" in {
      differ.diff(
        recorded = json"""{"a": 1.0, "b": [1, 2]}""",
        replayed = json"""{"b": [1, 2], "a": 1}"""
      ) shouldBe Vector.empty
    }

    "report changed, missing and added values with their paths" in {
      val recorded =
        json"""{"status": "ALLOCATED", "allocation": {"total": 10.11, "units": 3}, "history": [{"event": "a"}, {"event": "b"}]}"""
      val replayed =
        json"""{"status": "ALLOCATED", "allocation": {"total": 10.12, "units": 3}, "history": [{"event": "a"}], "extra": true}"""

      differ.diff(recorded = recorded, replayed = replayed) shouldBe Vector(
        JsonDifference(
          path = Vector("allocation", "total"),
          kind = DifferenceKind.Changed,
          recorded = Some(Json.fromBigDecimal(BigDecimal("10.11"))),
          replayed = Some(Json.fromBigDecimal(BigDecimal("10.12")))
        ),
        JsonDifference(
          path = Vector("history", "1"),
          kind = DifferenceKind.MissingInReplay,
          recorded = Some(json"""{"event": "b"}"""),
          replayed = None
        ),
        JsonDifference(
          path = Vector("extra"),
          kind = DifferenceKind.AddedInReplay,
          recorded = None,
          replayed = Some(Json.True)
        )
      )
    }

    "report a change of type at the place where it happens" in {
      differ.diff(recorded = json"""{"a": {"b": 1}}""", replayed = json"""{"a": [1]}""") shouldBe Vector(
        JsonDifference(
          path = Vector("a"),
          kind = DifferenceKind.Changed,
          recorded = Some(json"""{"b": 1}"""),
          replayed = Some(json"""[1]""")
        )
      )
    }
  }
}

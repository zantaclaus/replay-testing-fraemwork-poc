package replay.compare

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.CallName
import replay.model.DifferenceKind
import replay.model.DifferenceScope

class PathPatternSpec extends AnyWordSpec with Matchers {

  private def stateDifference(path: String*): RawDifference =
    RawDifference(
      scope = DifferenceScope.State,
      call = None,
      segments = path.toVector,
      kind = DifferenceKind.Changed,
      recorded = None,
      replayed = None
    )

  private def callDifference(dependency: String, method: String, path: String*): RawDifference =
    RawDifference(
      scope = DifferenceScope.Call,
      call = Some(CallName(dependency = dependency, method = method)),
      segments = path.toVector,
      kind = DifferenceKind.Changed,
      recorded = None,
      replayed = None
    )

  "PathPattern" should {
    "parse a state pattern and a call pattern" in {
      PathPattern.parse("state:/history/*/at") shouldBe Right(
        PathPattern(scope = DifferenceScope.State, call = None, segments = Vector("history", "*", "at"))
      )
      PathPattern.parse("call:quota.reserve:request/traceId") shouldBe Right(
        PathPattern(
          scope = DifferenceScope.Call,
          call = Some(CallName(dependency = "quota", method = "reserve")),
          segments = Vector("request", "traceId")
        )
      )
    }

    "cover a path and everything below it" in {
      val pattern = PathPattern.parse("state:/history/*/at").toOption.get
      pattern.covers(stateDifference("history", "3", "at")) shouldBe true
      pattern.covers(stateDifference("history", "3", "at", "zone")) shouldBe true
      pattern.covers(stateDifference("history", "3", "by")) shouldBe false
      pattern.covers(stateDifference("history")) shouldBe false
    }

    "match any depth with **" in {
      val pattern = PathPattern.parse("state:/**/updatedAt").toOption.get
      pattern.covers(stateDifference("updatedAt")) shouldBe true
      pattern.covers(stateDifference("items", "0", "meta", "updatedAt")) shouldBe true
      pattern.covers(stateDifference("items", "0", "meta")) shouldBe false
    }

    "cover a call path only for the same dependency and method" in {
      val pattern = PathPattern.parse("call:quota.reserve:request/traceId").toOption.get
      pattern.covers(callDifference("quota", "reserve", "request", "traceId")) shouldBe true
      pattern.covers(callDifference("quota", "release", "request", "traceId")) shouldBe false
      pattern.covers(callDifference("quota", "reserve")) shouldBe false
    }

    "refuse a pattern that would hide a whole state or a whole call" in {
      PathPattern.parse("state:/**") shouldBe Left(
        "pattern 'state:/**' is too wide: it would hide a whole state or a whole call"
      )
      PathPattern.parse("state:/*") shouldBe Left(
        "pattern 'state:/*' is too wide: it would hide a whole state or a whole call"
      )
      PathPattern.parse("call:quota.reserve:request") shouldBe Left(
        "pattern 'call:quota.reserve:request' is too wide: it would hide a whole state or a whole call"
      )
      PathPattern.parse("call:quota.reserve:*/traceId") shouldBe Left(
        "pattern 'call:quota.reserve:*/traceId' is too wide: it would hide a whole state or a whole call"
      )
    }

    "refuse a pattern it cannot read" in {
      PathPattern.parse("allocation/total") shouldBe Left(
        "pattern 'allocation/total' must start with 'state:' or 'call:'"
      )
      PathPattern.parse("call:quota:request/x") shouldBe Left("call 'quota' must be 'dependency.method'")
    }
  }
}

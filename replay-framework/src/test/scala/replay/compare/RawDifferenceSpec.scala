package replay.compare

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.CallName
import replay.model.DifferenceKind
import replay.model.DifferenceScope

class RawDifferenceSpec extends AnyWordSpec with Matchers {

  private def state(segments: String*): RawDifference =
    RawDifference(
      scope = DifferenceScope.State,
      call = None,
      segments = segments.toVector,
      kind = DifferenceKind.Changed,
      recorded = None,
      replayed = None
    )

  private def call(segments: String*): RawDifference =
    RawDifference(
      scope = DifferenceScope.Call,
      call = Some(CallName(dependency = "quota", method = "reserve")),
      segments = segments.toVector,
      kind = DifferenceKind.Changed,
      recorded = None,
      replayed = None
    )

  "RawDifference" should {
    "write the path of a state as its segments, each after a slash" in {
      state("history", "2", "at").path shouldBe "/history/2/at"
    }

    "write the path of a whole state as one slash" in {
      state().path shouldBe "/"
    }

    "write the path of a whole call as dependency.method" in {
      call().path shouldBe "quota.reserve"
    }

    "write a path inside a call after the name of the call" in {
      call("request", "lines", "0", "sku").path shouldBe "quota.reserve:request/lines/0/sku"
    }

    "replace list positions by a star in the general path" in {
      state("history", "2", "at").generalPath shouldBe "/history/*/at"
      state("history", "15", "at").generalPath shouldBe "/history/*/at"
      call("request", "lines", "0", "sku").generalPath shouldBe "quota.reserve:request/lines/*/sku"
    }

    "keep a segment that is not a number in the general path" in {
      state("line2", "2a", "", "-1").generalPath shouldBe "/line2/2a//-1"
      call().generalPath shouldBe "quota.reserve"
    }
  }
}

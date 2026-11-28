package replay.model

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class ComparisonRuleSpec extends AnyWordSpec with Matchers {

  "RuleStatus" should {
    // The Markdown and the HTML report tell an approved rule from a proposed one by this name.
    "name its two statuses the way the reports spell them" in {
      Vector[RuleStatus](RuleStatus.Approved, RuleStatus.Proposed).map(_.name) shouldBe Vector("approved", "proposed")
    }
  }

  "RuleKind" should {
    "name its four kinds the way the report shows them" in {
      val kinds =
        Vector[RuleKind](RuleKind.Ignore, RuleKind.ExpectedDifference, RuleKind.PresenceOnly, RuleKind.MaskedValue)

      kinds.map(_.name) shouldBe Vector("ignore", "expected difference", "presence only", "masked value")
    }
  }
}

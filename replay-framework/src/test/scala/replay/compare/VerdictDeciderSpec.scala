package replay.compare

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.CallName
import replay.model.DifferenceKind
import replay.model.DifferenceScope
import replay.model.Reason
import replay.model.ReasonKind
import replay.model.Verdict

class VerdictDeciderSpec extends AnyWordSpec with Matchers {

  private val decider = new VerdictDecider

  private def state(kind: DifferenceKind, path: String*): RawDifference =
    RawDifference(
      scope = DifferenceScope.State,
      call = None,
      segments = path.toVector,
      kind = kind,
      recorded = None,
      replayed = None
    )

  private def call(kind: DifferenceKind, dependency: String, method: String): RawDifference =
    RawDifference(
      scope = DifferenceScope.Call,
      call = Some(CallName(dependency = dependency, method = method)),
      segments = Vector.empty,
      kind = kind,
      recorded = None,
      replayed = None
    )

  "VerdictDecider" should {
    "say Match when nothing differs" in {
      decider.decide(Vector.empty) shouldBe (Verdict.Match -> Reason.none)
    }

    "say Expected difference when every difference is covered by an approved rule" in {
      val judged = Vector(
        JudgedDifference(difference = state(DifferenceKind.Changed, "allocation", "total"), ruleId = Some("rounding")),
        JudgedDifference(difference = state(DifferenceKind.Changed, "fee"), ruleId = Some("fees"))
      )
      decider.decide(judged) shouldBe (Verdict.ExpectedDifference -> Reason(
        kind = ReasonKind.ApprovedRules,
        detail = "fees, rounding"
      ))
    }

    "say Mismatch when one difference is not covered, and group by a signature without list positions" in {
      val judged = Vector(
        JudgedDifference(difference = state(DifferenceKind.MissingInReplay, "history", "2"), ruleId = None),
        JudgedDifference(difference = state(DifferenceKind.MissingInReplay, "history", "5"), ruleId = None),
        JudgedDifference(difference = call(DifferenceKind.MissingCall, "notifier", "notify"), ruleId = None),
        JudgedDifference(difference = state(DifferenceKind.Changed, "allocation", "total"), ruleId = Some("rounding"))
      )
      decider.decide(judged) shouldBe (Verdict.Mismatch -> Reason(
        kind = ReasonKind.Difference,
        detail = "call notifier.notify missing + state /history/* missing"
      ))
    }

    "name an unrecorded call as the reason" in {
      val judged = Vector(JudgedDifference(
        difference = call(DifferenceKind.UnrecordedCall, "catalog", "checkStock"),
        ruleId = None
      ))
      decider.decide(judged) shouldBe (Verdict.Mismatch -> Reason(
        kind = ReasonKind.UnrecordedCall,
        detail = "call catalog.checkStock unrecorded"
      ))
    }
  }
}

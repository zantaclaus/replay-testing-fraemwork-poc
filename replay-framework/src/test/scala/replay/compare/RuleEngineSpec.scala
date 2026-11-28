package replay.compare

import io.circe.Json
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.model.ComparisonRule
import replay.model.DifferenceKind
import replay.model.DifferenceScope
import replay.model.ReplayError
import replay.model.RuleKind
import replay.model.RuleStatus

class RuleEngineSpec extends AnyWordSpec with Matchers {

  private def rule(
      id: String,
      pattern: String,
      kind: RuleKind,
      status: RuleStatus = RuleStatus.Approved
  ): ComparisonRule =
    ComparisonRule(id = id, pattern = pattern, kind = kind, reason = "spec", status = status)

  private def engine(rules: ComparisonRule*): RuleEngine = {
    val adapter = mock(classOf[ReplayAdapter])
    doReturn(rules).when(adapter).comparisonRules
    new RuleEngine(adapter, TestSettings.load())
  }

  private def difference(kind: DifferenceKind, recorded: Option[Json], path: String*): RawDifference =
    RawDifference(
      scope = DifferenceScope.State,
      call = None,
      segments = path.toVector,
      kind = kind,
      recorded = recorded,
      replayed = Some(Json.fromInt(2))
    )

  private val changedTotal = difference(DifferenceKind.Changed, Some(Json.fromInt(1)), "allocation", "total")

  "RuleEngine" should {
    "drop a difference that an ignore rule covers" in {
      engine(rule("r1", "state:/allocation/total", RuleKind.Ignore)).judge(Vector(changedTotal)) shouldBe
        RuleOutcome(differences = Vector.empty, hits = Vector("r1"), proposedHits = Vector.empty)
    }

    "keep a difference that an expected-difference rule covers, and mark it" in {
      engine(rule("r1", "state:/allocation/total", RuleKind.ExpectedDifference)).judge(Vector(changedTotal)) shouldBe
        RuleOutcome(
          differences = Vector(JudgedDifference(difference = changedTotal, ruleId = Some("r1"))),
          hits = Vector("r1"),
          proposedHits = Vector.empty
        )
    }

    "let a presence-only rule accept a changed value but not a missing one" in {
      val rules = engine(rule("r1", "state:/allocation/total", RuleKind.PresenceOnly))
      val missing = difference(DifferenceKind.MissingInReplay, Some(Json.fromInt(1)), "allocation", "total")

      rules.judge(Vector(changedTotal)) shouldBe RuleOutcome(
        differences = Vector.empty,
        hits = Vector("r1"),
        proposedHits = Vector.empty
      )
      rules.judge(Vector(missing)) shouldBe
        RuleOutcome(
          differences = Vector(JudgedDifference(difference = missing, ruleId = None)),
          hits = Vector.empty,
          proposedHits = Vector.empty
        )
    }

    "let a masked-value rule accept only a value that was masked at the source" in {
      val rules = engine(rule("r1", "state:/allocation/total", RuleKind.MaskedValue))
      val masked = difference(DifferenceKind.Changed, Some(Json.fromString("***")), "allocation", "total")

      rules.judge(Vector(masked)) shouldBe RuleOutcome(
        differences = Vector.empty,
        hits = Vector("r1"),
        proposedHits = Vector.empty
      )
      rules.judge(Vector(changedTotal)) shouldBe
        RuleOutcome(
          differences = Vector(JudgedDifference(difference = changedTotal, ruleId = None)),
          hits = Vector.empty,
          proposedHits = Vector.empty
        )
    }

    "only report what a proposed rule would cover" in {
      engine(rule("r1", "state:/allocation/total", RuleKind.Ignore, RuleStatus.Proposed)).judge(
        Vector(changedTotal)
      ) shouldBe
        RuleOutcome(
          differences = Vector(JudgedDifference(difference = changedTotal, ruleId = None)),
          hits = Vector.empty,
          proposedHits = Vector("r1")
        )
    }

    "refuse a rule that would hide a whole state, and a rule id used twice" in {
      engine(rule("wide", "state:/**", RuleKind.Ignore)).validate shouldBe Left(
        ReplayError.Setup(
          "comparison rules refused: pattern 'state:/**' is too wide: it would hide a whole state or a whole call"
        )
      )
      engine(rule("same", "state:/a", RuleKind.Ignore), rule("same", "state:/b", RuleKind.Ignore)).validate shouldBe Left(
        ReplayError.Setup("comparison rules refused: rule id 'same' is used twice")
      )
    }
  }
}

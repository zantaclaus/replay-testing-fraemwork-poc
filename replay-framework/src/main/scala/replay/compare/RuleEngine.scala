package replay.compare

import com.google.inject.Inject
import com.google.inject.Singleton
import replay.adapter.ReplayAdapter
import replay.config.ReplaySettings
import replay.model.ComparisonRule
import replay.model.DifferenceKind
import replay.model.ReplayError
import replay.model.RuleKind
import replay.model.RuleStatus

final case class RuleOutcome(
    differences: Vector[JudgedDifference],
    hits: Vector[String],
    proposedHits: Vector[String]
)

// Applies the adapter's comparison rules to the differences of one run.
@Singleton
class RuleEngine @Inject() (replayAdapter: ReplayAdapter, replaySettings: ReplaySettings) {

  private val compiled: Either[ReplayError, Vector[(ComparisonRule, PathPattern)]] =
    compile(replayAdapter.comparisonRules)

  private val approved = rulesWith(RuleStatus.Approved)
  private val proposed = rulesWith(RuleStatus.Proposed)

  def validate: Either[ReplayError, Unit] = compiled.map(_ => ())

  def ruleIds: Vector[String] = replayAdapter.comparisonRules.map(_.id).toVector

  def judge(differences: Vector[RawDifference]): RuleOutcome =
    differences.foldLeft(RuleOutcome(differences = Vector.empty, hits = Vector.empty, proposedHits = Vector.empty)) {
      (outcome, difference) =>
        firstApplying(rules = approved, difference = difference) match {
          case Some(rule) if rule.kind == RuleKind.ExpectedDifference =>
            outcome.copy(
              differences = outcome.differences :+ JudgedDifference(difference = difference, ruleId = Some(rule.id)),
              hits = outcome.hits :+ rule.id
            )
          case Some(rule) => outcome.copy(hits = outcome.hits :+ rule.id)
          case None =>
            outcome.copy(
              differences = outcome.differences :+ JudgedDifference(difference = difference, ruleId = None),
              proposedHits = outcome.proposedHits ++ firstApplying(rules = proposed, difference = difference).map(_.id)
            )
        }
    }

  private def firstApplying(
      rules: Vector[(ComparisonRule, PathPattern)],
      difference: RawDifference
  ): Option[ComparisonRule] =
    rules.collectFirst {
      case (rule, pattern) if pattern.covers(difference) && applies(rule = rule, difference = difference) => rule
    }

  private def applies(rule: ComparisonRule, difference: RawDifference): Boolean = rule.kind match {
    case RuleKind.Ignore | RuleKind.ExpectedDifference => true
    case RuleKind.PresenceOnly => difference.kind == DifferenceKind.Changed
    case RuleKind.MaskedValue => difference.recorded.flatMap(_.asString).exists(replaySettings.maskTokens.contains)
  }

  private def rulesWith(status: RuleStatus): Vector[(ComparisonRule, PathPattern)] =
    compiled.getOrElse(Vector.empty).filter { case (rule, _) => rule.status == status }

  private def compile(rules: Seq[ComparisonRule]): Either[ReplayError, Vector[(ComparisonRule, PathPattern)]] = {
    val duplicates = rules.groupBy(_.id).collect { case (id, same) if same.size > 1 => id }.toVector.sorted
    val parsed = rules.toVector.map(rule => PathPattern.parse(rule.pattern).map(pattern => rule -> pattern))
    val refused =
      parsed.collect { case Left(problem) => problem } ++ duplicates.map(id => s"rule id '$id' is used twice")
    if (refused.isEmpty) Right(parsed.collect { case Right(pair) => pair })
    else Left(ReplayError.Setup(s"comparison rules refused: ${refused.mkString("; ")}"))
  }
}

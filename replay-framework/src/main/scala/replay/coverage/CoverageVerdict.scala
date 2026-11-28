package replay.coverage

import com.google.inject.Inject
import com.google.inject.Singleton
import java.util.Locale

final case class CoverageFacts(
    fullDays: Int,
    unfinishedHours: Int,
    errorShare: Double,
    measured: Boolean,
    gapLines: Int,
    selectedRunsOnly: Boolean
)

final case class CoverageResult(
    verdict: String,
    why: Vector[String]
)

// R7: "covered" or "not covered" is only said when the session can carry that claim. Otherwise: no verdict, and why.
@Singleton
class CoverageVerdict @Inject() () {

  private val MinFullDays = 3
  private val MaxErrorShare = 0.01

  def decide(facts: CoverageFacts): CoverageResult = {
    val blockers = Vector(
      Some("only selected runs were replayed, not the full window").filter(_ => facts.selectedRunsOnly),
      Some(s"the window is ${facts.fullDays} full days, at least $MinFullDays are needed")
        .filter(_ => facts.fullDays < MinFullDays),
      Some(s"${facts.unfinishedHours} hours are not done").filter(_ => facts.unfinishedHours > 0),
      Some(
        "the error share is %.2f%%, at most %.0f%% is allowed"
          .formatLocal(Locale.ROOT, facts.errorShare * 100, MaxErrorShare * 100)
      )
        .filter(_ => facts.errorShare > MaxErrorShare),
      if (facts.measured) None else Some("coverage was not measured")
    ).flatten
    if (blockers.nonEmpty) CoverageResult(verdict = CoverageVerdict.NoVerdict, why = blockers)
    else if (facts.gapLines == 0) CoverageResult(verdict = CoverageVerdict.Covered, why = Vector.empty)
    else
      CoverageResult(
        verdict = CoverageVerdict.NotCovered,
        why = Vector(s"${facts.gapLines} lines were never or only partly run")
      )
  }
}

object CoverageVerdict {
  val Covered = "covered"
  val NotCovered = "not covered"
  val NoVerdict = "no verdict"
}

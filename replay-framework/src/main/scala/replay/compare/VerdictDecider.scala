package replay.compare

import com.google.inject.Inject
import com.google.inject.Singleton
import replay.model.DifferenceKind
import replay.model.Reason
import replay.model.ReasonKind
import replay.model.Verdict

// Turns the judged differences of one run into its verdict and reason (R2).
@Singleton
class VerdictDecider @Inject() () {

  private val MaxSignatureParts = 4

  def decide(judged: Vector[JudgedDifference]): (Verdict, Reason) = {
    val uncovered = judged.filter(_.ruleId.isEmpty).map(_.difference)
    if (uncovered.nonEmpty) Verdict.Mismatch -> Reason(kind = mismatchKind(uncovered), detail = signature(uncovered))
    else if (judged.nonEmpty)
      Verdict.ExpectedDifference -> Reason(
        kind = ReasonKind.ApprovedRules,
        detail = judged.flatMap(_.ruleId).distinct.sorted.mkString(", ")
      )
    else Verdict.Match -> Reason.none
  }

  private def mismatchKind(uncovered: Vector[RawDifference]): ReasonKind =
    if (uncovered.exists(_.kind == DifferenceKind.UnrecordedCall)) ReasonKind.UnrecordedCall
    else ReasonKind.Difference

  // The signature is the group key in the report: the same set of differences gives the same text.
  private def signature(uncovered: Vector[RawDifference]): String = {
    val parts = uncovered.map(describe).distinct.sorted
    val shown = parts.take(MaxSignatureParts).mkString(" + ")
    if (parts.size > MaxSignatureParts) s"$shown + ${parts.size - MaxSignatureParts} more" else shown
  }

  private def describe(difference: RawDifference): String = difference.kind match {
    case DifferenceKind.MissingCall => s"call ${difference.generalPath} missing"
    case DifferenceKind.UnrecordedCall => s"call ${difference.generalPath} unrecorded"
    case DifferenceKind.OrderChanged => s"call order ${difference.generalPath} changed"
    case other => s"${difference.scope.name} ${difference.generalPath} ${other.name}"
  }
}

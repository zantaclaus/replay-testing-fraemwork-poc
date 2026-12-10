package replay.app.model

// How many recorded runs got each verdict of the framework.
final case class VerdictCounts(
    runs: Long,
    matched: Long,
    expected: Long,
    mismatch: Long,
    couldnt: Long
) {
  def plus(other: VerdictCounts): VerdictCounts =
    VerdictCounts(
      runs = runs + other.runs,
      matched = matched + other.matched,
      expected = expected + other.expected,
      mismatch = mismatch + other.mismatch,
      couldnt = couldnt + other.couldnt
    )
}

object VerdictCounts {
  val empty: VerdictCounts = VerdictCounts(runs = 0, matched = 0, expected = 0, mismatch = 0, couldnt = 0)

  // The framework writes a map from the name of a verdict to its count. A verdict without runs is not in the map.
  def of(runs: Long, verdicts: Map[String, Long]): VerdictCounts =
    VerdictCounts(
      runs = runs,
      matched = verdicts.getOrElse("match", 0L),
      expected = verdicts.getOrElse("expected", 0L),
      mismatch = verdicts.getOrElse("mismatch", 0L),
      couldnt = verdicts.getOrElse("couldnt", 0L)
    )
}

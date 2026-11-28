package replay.coverage

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class CoverageVerdictSpec extends AnyWordSpec with Matchers {

  private val verdict = new CoverageVerdict
  private val sound = CoverageFacts(
    fullDays = 3,
    unfinishedHours = 0,
    errorShare = 0.01,
    measured = true,
    gapLines = 0,
    selectedRunsOnly = false
  )

  "CoverageVerdict" should {
    "say covered for a sound session without gaps" in {
      verdict.decide(sound) shouldBe CoverageResult(verdict = "covered", why = Vector.empty)
    }

    "say not covered for a sound session with gaps" in {
      verdict.decide(sound.copy(gapLines = 12)) shouldBe
        CoverageResult(verdict = "not covered", why = Vector("12 lines were never or only partly run"))
    }

    "give no verdict, and every reason, when the session cannot carry one" in {
      val weak = CoverageFacts(
        fullDays = 2,
        unfinishedHours = 4,
        errorShare = 0.025,
        measured = false,
        gapLines = 0,
        selectedRunsOnly = true
      )
      verdict.decide(weak) shouldBe CoverageResult(
        verdict = "no verdict",
        why = Vector(
          "only selected runs were replayed, not the full window",
          "the window is 2 full days, at least 3 are needed",
          "4 hours are not done",
          "the error share is 2.50%, at most 1% is allowed",
          "coverage was not measured"
        )
      )
    }
  }
}

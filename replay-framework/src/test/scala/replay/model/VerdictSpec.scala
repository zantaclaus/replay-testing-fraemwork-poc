package replay.model

import io.circe.Json
import io.circe.syntax.EncoderOps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class VerdictSpec extends AnyWordSpec with Matchers {

  private val verdictNames = Vector("match", "expected", "mismatch", "couldnt")
  private val verdicts =
    Vector[Verdict](Verdict.Match, Verdict.ExpectedDifference, Verdict.Mismatch, Verdict.CouldntReplay)

  private val reasonNames = Vector(
    "none",
    "out of scope",
    "missing data",
    "bad input",
    "timeout",
    "unit failed",
    "unrecorded call",
    "new-path error",
    "difference",
    "approved rules"
  )
  private val reasonKinds = Vector[ReasonKind](
    ReasonKind.None,
    ReasonKind.OutOfScope,
    ReasonKind.MissingData,
    ReasonKind.BadInput,
    ReasonKind.Timeout,
    ReasonKind.UnitFailed,
    ReasonKind.UnrecordedCall,
    ReasonKind.NewPathError,
    ReasonKind.Difference,
    ReasonKind.ApprovedRules
  )

  "Verdict" should {
    "list the four verdicts in the order a report shows them" in {
      Verdict.all shouldBe verdicts
    }

    "parse the name of every verdict" in {
      verdictNames.map(Verdict.parse) shouldBe verdicts.map(Right(_))
    }

    "refuse a name it does not know, and a title in place of a name" in {
      Verdict.parse("maybe") shouldBe Left("unknown verdict 'maybe'")
      Verdict.parse("Expected difference") shouldBe Left("unknown verdict 'Expected difference'")
    }

    "have a title for people" in {
      verdicts.map(_.title) shouldBe Vector("Match", "Expected difference", "Mismatch", "Couldn't replay")
    }

    "be written to JSON as its name, and read back" in {
      verdicts.map(_.asJson) shouldBe verdictNames.map(Json.fromString)
      verdictNames.map(name => Json.fromString(name).as[Verdict]) shouldBe verdicts.map(Right(_))
    }

    "fail to read JSON that names no verdict" in {
      Json.fromString("maybe").as[Verdict].left.map(_.message) shouldBe Left("unknown verdict 'maybe'")
    }
  }

  "ReasonKind" should {
    "list every kind once" in {
      ReasonKind.all shouldBe reasonKinds
    }

    "parse the name of every kind" in {
      reasonNames.map(ReasonKind.parse) shouldBe reasonKinds.map(Right(_))
    }

    "refuse a name it does not know" in {
      ReasonKind.parse("whim") shouldBe Left("unknown reason kind 'whim'")
    }

    "count bad input, a timeout and a failed unit as replay errors, and nothing else" in {
      ReasonKind.all.filter(ReasonKind.replayErrors.contains) shouldBe
        Vector(ReasonKind.BadInput, ReasonKind.Timeout, ReasonKind.UnitFailed)
    }

    "be written to JSON as its name, and read back" in {
      reasonKinds.map(_.asJson) shouldBe reasonNames.map(Json.fromString)
      reasonNames.map(name => Json.fromString(name).as[ReasonKind]) shouldBe reasonKinds.map(Right(_))
    }

    "fail to read JSON that names no kind" in {
      Json.fromString("whim").as[ReasonKind].left.map(_.message) shouldBe Left("unknown reason kind 'whim'")
    }
  }
}

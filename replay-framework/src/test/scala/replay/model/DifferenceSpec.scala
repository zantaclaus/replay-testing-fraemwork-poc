package replay.model

import io.circe.Json
import io.circe.syntax.EncoderOps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class DifferenceSpec extends AnyWordSpec with Matchers {

  private val kindNames = Vector("changed", "missing", "added", "call missing", "call unrecorded", "order changed")
  private val kinds = Vector[DifferenceKind](
    DifferenceKind.Changed,
    DifferenceKind.MissingInReplay,
    DifferenceKind.AddedInReplay,
    DifferenceKind.MissingCall,
    DifferenceKind.UnrecordedCall,
    DifferenceKind.OrderChanged
  )

  private val scopeNames = Vector("state", "call")
  private val scopes = Vector[DifferenceScope](DifferenceScope.State, DifferenceScope.Call)

  private val uncovered = Difference(
    scope = DifferenceScope.State,
    path = "/allocation/total",
    kind = DifferenceKind.Changed,
    recorded = Some("10.11"),
    replayed = Some("10.12"),
    ruleId = None
  )

  "DifferenceKind" should {
    "list every kind once" in {
      DifferenceKind.all shouldBe kinds
    }

    "parse the name of every kind" in {
      kindNames.map(DifferenceKind.parse) shouldBe kinds.map(Right(_))
    }

    "refuse a name it does not know" in {
      DifferenceKind.parse("renamed") shouldBe Left("unknown difference kind 'renamed'")
      DifferenceKind.parse("Changed") shouldBe Left("unknown difference kind 'Changed'")
    }

    "be written to JSON as its name, and read back" in {
      kinds.map(_.asJson) shouldBe kindNames.map(Json.fromString)
      kindNames.map(name => Json.fromString(name).as[DifferenceKind]) shouldBe kinds.map(Right(_))
    }

    "fail to read JSON that names no kind" in {
      Json.fromString("renamed").as[DifferenceKind].left.map(_.message) shouldBe
        Left("unknown difference kind 'renamed'")
    }
  }

  "DifferenceScope" should {
    "parse the name of every scope" in {
      scopeNames.map(DifferenceScope.parse) shouldBe scopes.map(Right(_))
    }

    "refuse a name it does not know" in {
      DifferenceScope.parse("header") shouldBe Left("unknown difference scope 'header'")
      DifferenceScope.parse("State") shouldBe Left("unknown difference scope 'State'")
    }

    "be written to JSON as its name, and read back" in {
      scopes.map(_.asJson) shouldBe scopeNames.map(Json.fromString)
      scopeNames.map(name => Json.fromString(name).as[DifferenceScope]) shouldBe scopes.map(Right(_))
    }

    "fail to read JSON that names no scope" in {
      Json.fromString("header").as[DifferenceScope].left.map(_.message) shouldBe
        Left("unknown difference scope 'header'")
    }
  }

  "Difference" should {
    "be covered when a rule explains it" in {
      uncovered.copy(ruleId = Some("rounding")).covered shouldBe true
    }

    "not be covered without a rule" in {
      uncovered.covered shouldBe false
    }
  }
}

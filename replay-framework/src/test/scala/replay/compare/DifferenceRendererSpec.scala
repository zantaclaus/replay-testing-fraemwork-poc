package replay.compare

import io.circe.Json
import io.circe.literal.JsonStringContext
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.adapter.ReplayAdapter
import replay.model.CallName
import replay.model.Difference
import replay.model.DifferenceKind
import replay.model.DifferenceScope
import replay.model.ReplayError

class DifferenceRendererSpec extends AnyWordSpec with Matchers {

  private val reserve = CallName(dependency = "quota", method = "reserve")
  private val release = CallName(dependency = "quota", method = "release")

  private def renderer(allowlist: Vector[String]): DifferenceRenderer = {
    val adapter = mock(classOf[ReplayAdapter])
    doReturn(allowlist).when(adapter).reportAllowlist
    new DifferenceRenderer(adapter)
  }

  private def changedState(path: Vector[String], recorded: Json, replayed: Json): RawDifference =
    RawDifference(
      scope = DifferenceScope.State,
      call = None,
      segments = path,
      kind = DifferenceKind.Changed,
      recorded = Some(recorded),
      replayed = Some(replayed)
    )

  private def changedUnits(call: CallName): RawDifference =
    RawDifference(
      scope = DifferenceScope.Call,
      call = Some(call),
      segments = Vector("request", "units"),
      kind = DifferenceKind.Changed,
      recorded = Some(Json.fromInt(5)),
      replayed = Some(Json.fromInt(6))
    )

  private def uncovered(difference: RawDifference): JudgedDifference =
    JudgedDifference(difference = difference, ruleId = None)

  "DifferenceRenderer" should {
    "show the values of a difference whose path is on the allowlist, with the rule that covers it" in {
      val status =
        changedState(path = Vector("status"), recorded = Json.fromString("NEW"), replayed = Json.fromString("PRICED"))

      renderer(Vector("state:/status")).render(
        JudgedDifference(difference = status, ruleId = Some("status-rename"))
      ) shouldBe Difference(
        scope = DifferenceScope.State,
        path = "/status",
        kind = DifferenceKind.Changed,
        recorded = Some("\"NEW\""),
        replayed = Some("\"PRICED\""),
        ruleId = Some("status-rename")
      )
    }

    "show only the type and the size of a value that is not on the allowlist" in {
      val summaries = Vector(
        Json.Null -> "null",
        Json.True -> "boolean",
        Json.fromInt(42) -> "number",
        Json.fromString("gold") -> "string(4)",
        json"""[1, 2, 3]""" -> "array(3)",
        json"""{"id": "a-1", "tier": "gold"}""" -> "object(2 keys)"
      )
      val hiding = renderer(Vector("state:/status"))

      summaries.map { case (value, _) =>
        hiding.render(uncovered(
          RawDifference(
            scope = DifferenceScope.State,
            call = None,
            segments = Vector("account"),
            kind = DifferenceKind.MissingInReplay,
            recorded = Some(value),
            replayed = None
          )
        ))
      } shouldBe summaries.map { case (_, summary) =>
        Difference(
          scope = DifferenceScope.State,
          path = "/account",
          kind = DifferenceKind.MissingInReplay,
          recorded = Some(summary),
          replayed = None,
          ruleId = None
        )
      }
    }

    "show a value below an allowlisted path, and hide the one beside it" in {
      val allowing = renderer(Vector("state:/allocation"))
      def total(parent: String): RawDifference =
        changedState(path = Vector(parent, "total"), recorded = Json.fromInt(540), replayed = Json.fromInt(600))

      allowing.render(uncovered(total("allocation"))) shouldBe Difference(
        scope = DifferenceScope.State,
        path = "/allocation/total",
        kind = DifferenceKind.Changed,
        recorded = Some("540"),
        replayed = Some("600"),
        ruleId = None
      )
      allowing.render(uncovered(total("invoice"))) shouldBe Difference(
        scope = DifferenceScope.State,
        path = "/invoice/total",
        kind = DifferenceKind.Changed,
        recorded = Some("number"),
        replayed = Some("number"),
        ruleId = None
      )
    }

    "show a request value only for the call that the allowlist names" in {
      val allowing = renderer(Vector("call:quota.reserve:request/units"))

      allowing.render(uncovered(changedUnits(reserve))) shouldBe Difference(
        scope = DifferenceScope.Call,
        path = "quota.reserve:request/units",
        kind = DifferenceKind.Changed,
        recorded = Some("5"),
        replayed = Some("6"),
        ruleId = None
      )
      allowing.render(uncovered(changedUnits(release))) shouldBe Difference(
        scope = DifferenceScope.Call,
        path = "quota.release:request/units",
        kind = DifferenceKind.Changed,
        recorded = Some("number"),
        replayed = Some("number"),
        ruleId = None
      )
    }

    "cut a shown value after 160 characters" in {
      val long =
        changedState(path = Vector("note"), recorded = Json.fromString("x" * 200), replayed = Json.fromString("short"))

      renderer(Vector("state:/note")).render(uncovered(long)) shouldBe Difference(
        scope = DifferenceScope.State,
        path = "/note",
        kind = DifferenceKind.Changed,
        recorded = Some("\"" + "x" * 159),
        replayed = Some("\"short\""),
        ruleId = None
      )
    }

    "accept an allowlist of patterns it can read" in {
      renderer(Vector("state:/status", "call:quota.reserve:request/units")).validate shouldBe Right(())
      renderer(Vector.empty).validate shouldBe Right(())
    }

    "refuse an allowlist with a pattern it cannot read, and then show no value at all" in {
      val refusing = renderer(Vector("state:/status", "status", "state:/**"))

      refusing.validate shouldBe Left(
        ReplayError.Setup(
          "report allowlist refused: pattern 'status' must start with 'state:' or 'call:'; " +
            "pattern 'state:/**' is too wide: it would hide a whole state or a whole call"
        )
      )
      refusing.render(uncovered(
        changedState(path = Vector("status"), recorded = Json.fromString("NEW"), replayed = Json.fromString("PRICED"))
      )) shouldBe Difference(
        scope = DifferenceScope.State,
        path = "/status",
        kind = DifferenceKind.Changed,
        recorded = Some("string(3)"),
        replayed = Some("string(6)"),
        ruleId = None
      )
    }
  }
}

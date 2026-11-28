package replay.model

import io.circe.jawn.decode
import io.circe.literal.JsonStringContext
import io.circe.syntax.EncoderOps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class RunResultSpec extends AnyWordSpec with Matchers {

  private val mismatch = RunResult(
    runId = "r-2026112807-000001",
    verdict = Verdict.Mismatch,
    reason = Reason(kind = ReasonKind.Difference, detail = "state /allocation/total changed"),
    differences = Vector(
      Difference(
        scope = DifferenceScope.State,
        path = "/allocation/total",
        kind = DifferenceKind.Changed,
        recorded = Some("10.11"),
        replayed = Some("10.12"),
        ruleId = None
      ),
      Difference(
        scope = DifferenceScope.Call,
        path = "quota.reserve:request/traceId",
        kind = DifferenceKind.MissingInReplay,
        recorded = Some("string(12)"),
        replayed = None,
        ruleId = Some("trace-id")
      )
    ),
    ruleHits = Vector("trace-id"),
    proposedRuleHits = Vector("rounding"),
    outcome = Some("allocated"),
    micros = 1830L
  )

  private val matched = RunResult(
    runId = "r-2026112807-000002",
    verdict = Verdict.Match,
    reason = Reason.none,
    differences = Vector.empty,
    ruleHits = Vector.empty,
    proposedRuleHits = Vector.empty,
    outcome = None,
    micros = 412L
  )

  "RunResult" should {
    "be written with the names of its verdict, reason, scopes and kinds" in {
      mismatch.asJson shouldBe json"""{
        "runId": "r-2026112807-000001",
        "verdict": "mismatch",
        "reason": {"kind": "difference", "detail": "state /allocation/total changed"},
        "differences": [
          {
            "scope": "state",
            "path": "/allocation/total",
            "kind": "changed",
            "recorded": "10.11",
            "replayed": "10.12",
            "ruleId": null
          },
          {
            "scope": "call",
            "path": "quota.reserve:request/traceId",
            "kind": "missing",
            "recorded": "string(12)",
            "replayed": null,
            "ruleId": "trace-id"
          }
        ],
        "ruleHits": ["trace-id"],
        "proposedRuleHits": ["rounding"],
        "outcome": "allocated",
        "micros": 1830
      }"""
    }

    "be written without a reason and an outcome when it has none" in {
      matched.asJson shouldBe json"""{
        "runId": "r-2026112807-000002",
        "verdict": "match",
        "reason": {"kind": "none", "detail": ""},
        "differences": [],
        "ruleHits": [],
        "proposedRuleHits": [],
        "outcome": null,
        "micros": 412
      }"""
    }

    "be read back from the one line it is written as" in {
      val lines = Vector(mismatch, matched).map(_.asJson.noSpaces)

      lines.map(_.contains("\n")) shouldBe Vector(false, false)
      lines.map(line => decode[RunResult](line)) shouldBe Vector(Right(mismatch), Right(matched))
    }

    "fail to read a line with a verdict it does not know, and say where" in {
      val line = matched.asJson.mapObject(_.add(key = "verdict", value = "maybe".asJson))

      line.as[RunResult].left.map(_.getMessage) shouldBe Left("DecodingFailure at .verdict: unknown verdict 'maybe'")
    }

    "fail to read a line with a difference of a kind it does not know, and say where" in {
      val differences = json"""[{"scope": "state", "path": "/fee", "kind": "renamed"}]"""
      val line = mismatch.asJson.mapObject(_.add(key = "differences", value = differences))

      line.as[RunResult].left.map(_.getMessage) shouldBe
        Left("DecodingFailure at .differences[0].kind: unknown difference kind 'renamed'")
    }
  }
}

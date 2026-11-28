package replay.model

import io.circe.jawn.decode
import io.circe.literal.JsonStringContext
import io.circe.syntax.EncoderOps
import java.time.LocalDate
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class UnitSummarySpec extends AnyWordSpec with Matchers {

  private val group = GroupSummary(
    verdict = Verdict.Mismatch,
    reasonKind = ReasonKind.Difference,
    reason = "state /allocation/total changed",
    runs = 12L,
    examples = Vector(RunRef(hour = "2026112807", runId = "r-2026112807-000001")),
    differences = Vector(
      Difference(
        scope = DifferenceScope.State,
        path = "/allocation/total",
        kind = DifferenceKind.Changed,
        recorded = Some("10.11"),
        replayed = Some("10.12"),
        ruleId = None
      )
    )
  )

  private val summary = UnitSummary(
    hour = "2026112807",
    done = true,
    failure = None,
    runs = 500L,
    verdicts = Map("match" -> 488L, "mismatch" -> 12L),
    groups = Vector(group),
    ruleHits = Map("trace-id" -> 37L),
    proposedRuleHits = Map("rounding" -> 4L),
    replayMs = 8200L,
    slowestRunMicros = 91000L,
    peakHeapMb = 340L
  )

  "GroupSummary" should {
    "be keyed by its verdict, the kind of its reason and the reason" in {
      group.key shouldBe "mismatch|difference|state /allocation/total changed"
    }
  }

  "UnitSummary" should {
    "count every expected run of a failed hour as couldn't replay" in {
      val failed = UnitSummary.failed(
        hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 7),
        reason = "the worker ended with exit code 137",
        expectedRuns = 21000L
      )

      failed shouldBe UnitSummary(
        hour = "2026112807",
        done = false,
        failure = Some("the worker ended with exit code 137"),
        runs = 21000L,
        verdicts = Map("couldnt" -> 21000L),
        groups = Vector(
          GroupSummary(
            verdict = Verdict.CouldntReplay,
            reasonKind = ReasonKind.UnitFailed,
            reason = "the worker ended with exit code 137",
            runs = 21000L,
            examples = Vector.empty,
            differences = Vector.empty
          )
        ),
        ruleHits = Map.empty,
        proposedRuleHits = Map.empty,
        replayMs = 0L,
        slowestRunMicros = 0L,
        peakHeapMb = 0L
      )
    }

    "be written as the unit.json of its hour" in {
      summary.asJson shouldBe json"""{
        "hour": "2026112807",
        "done": true,
        "failure": null,
        "runs": 500,
        "verdicts": {"match": 488, "mismatch": 12},
        "groups": [
          {
            "verdict": "mismatch",
            "reasonKind": "difference",
            "reason": "state /allocation/total changed",
            "runs": 12,
            "examples": [{"hour": "2026112807", "runId": "r-2026112807-000001"}],
            "differences": [
              {
                "scope": "state",
                "path": "/allocation/total",
                "kind": "changed",
                "recorded": "10.11",
                "replayed": "10.12",
                "ruleId": null
              }
            ]
          }
        ],
        "ruleHits": {"trace-id": 37},
        "proposedRuleHits": {"rounding": 4},
        "replayMs": 8200,
        "slowestRunMicros": 91000,
        "peakHeapMb": 340
      }"""
    }

    "be read back from what it writes" in {
      val failed = UnitSummary.failed(
        hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 8),
        reason = "the worker ended with exit code 137",
        expectedRuns = 300L
      )

      Vector(summary, failed).map(written => decode[UnitSummary](written.asJson.noSpaces)) shouldBe
        Vector(Right(summary), Right(failed))
    }

    "fail to read a group with a reason of a kind it does not know, and say where" in {
      val groups = json"""[{"verdict": "mismatch", "reasonKind": "whim"}]"""
      val written = summary.asJson.mapObject(_.add(key = "groups", value = groups))

      written.as[UnitSummary].left.map(_.getMessage) shouldBe
        Left("DecodingFailure at .groups[0].reasonKind: unknown reason kind 'whim'")
    }
  }
}

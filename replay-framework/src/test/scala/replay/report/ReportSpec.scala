package replay.report

import io.circe.jawn.decode
import io.circe.literal.JsonStringContext
import io.circe.syntax.EncoderOps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.coverage.CoverageGap
import replay.model.Difference
import replay.model.DifferenceKind
import replay.model.DifferenceScope
import replay.model.ReasonKind
import replay.model.RunRef
import replay.model.Verdict

class ReportSpec extends AnyWordSpec with Matchers {

  private val report = Report(
    schemaVersion = Report.SchemaVersion,
    session = "20261128-070000-1a2b",
    agent = "fixture",
    createdAt = "2026-11-28T09:15:30.123Z",
    window = ReportWindow(from = "2026112807", to = "2026112809", hours = 2, fullDays = 0),
    totals = ReportTotals(
      runs = 800L,
      verdicts = Map("match" -> 488L, "mismatch" -> 12L, "couldnt" -> 300L),
      errorShare = 0.375
    ),
    groups = Vector(
      ReportGroup(
        verdict = Verdict.CouldntReplay,
        reasonKind = ReasonKind.UnitFailed,
        reason = "the worker ended with exit code 137",
        runs = 300L,
        share = 0.375,
        firstHour = "2026112808",
        lastHour = "2026112808",
        examples = Vector.empty,
        differences = Vector.empty,
        reproduce = ""
      ),
      ReportGroup(
        verdict = Verdict.Mismatch,
        reasonKind = ReasonKind.Difference,
        reason = "state /total changed",
        runs = 12L,
        share = 0.015,
        firstHour = "2026112807",
        lastHour = "2026112807",
        examples = Vector(RunRef(hour = "2026112807", runId = "r-0001")),
        differences = Vector(
          Difference(
            scope = DifferenceScope.State,
            path = "/total",
            kind = DifferenceKind.Changed,
            recorded = Some("1080"),
            replayed = Some("1200"),
            ruleId = None
          )
        ),
        reproduce =
          "./gradlew replayRun -Preplay.agent=fixture -Preplay.hour=2026112807 -Preplay.runIds=r-0001"
      )
    ),
    rules = Vector(
      ReportRule(
        id = "bulk-discount",
        pattern = "state:/total",
        kind = "expected difference",
        status = "proposed",
        reason = "the new path gives no bulk discount",
        hits = 0L,
        proposedHits = 12L
      )
    ),
    hours = Vector(
      ReportHour(
        hour = "2026112807",
        done = true,
        failure = None,
        runs = 500L,
        verdicts = Map("match" -> 488L, "mismatch" -> 12L),
        syncMs = 93000L,
        replayMs = 8200L,
        rawBytes = 5400000L,
        packBytes = 1200000L,
        queries = 11L,
        peakHeapMb = 340L
      ),
      ReportHour(
        hour = "2026112808",
        done = false,
        failure = Some("the worker ended with exit code 137"),
        runs = 300L,
        verdicts = Map("couldnt" -> 300L),
        syncMs = 61000L,
        replayMs = 0L,
        rawBytes = 3200000L,
        packBytes = 800000L,
        queries = 7L,
        peakHeapMb = 0L
      )
    ),
    coverage = ReportCoverage(
      verdict = "no verdict",
      why = Vector("the window is 0 full days, at least 3 are needed"),
      measured = true,
      classes = 3,
      lines = 4,
      coveredLines = 2,
      gapCount = 2,
      gaps = Vector(
        CoverageGap(
          className = "replay.fixture.PricingHandler",
          sourceFile = "PricingAgent.scala",
          line = 84,
          kind = "never run"
        )
      ),
      files = Vector(
        ReportSourceFile(
          path = "replay/fixture/PricingAgent.scala",
          lines = 4,
          coveredLines = 2,
          covered = Vector(81, 83),
          partlyRun = Vector(82),
          neverRun = Vector(84),
          source = Vector("package replay.fixture", "")
        )
      )
    ),
    resources = ReportResources(
      Vector(
        ResourceSeries(
          key = "processMb",
          title = "Process memory of all JVMs",
          unit = "MB",
          peak = 900.5,
          gapSeconds = 5.0,
          points = Vector(ResourcePoint(t = 0.0, v = 300.25), ResourcePoint(t = 5.0, v = 900.5))
        )
      )
    ),
    timings = ReportTimings(wallMs = 171000L, syncMs = 154000L, replayMs = 8200L),
    settings = Map("replay.workers" -> "3", "replay.sync.batchSize" -> "2000")
  )

  "Report" should {
    "be written as report.json, with the names of verdicts, reason kinds, scopes and difference kinds" in {
      report.asJson shouldBe json"""{
        "schemaVersion": 3,
        "session": "20261128-070000-1a2b",
        "agent": "fixture",
        "createdAt": "2026-11-28T09:15:30.123Z",
        "window": {"from": "2026112807", "to": "2026112809", "hours": 2, "fullDays": 0},
        "totals": {"runs": 800, "verdicts": {"match": 488, "mismatch": 12, "couldnt": 300}, "errorShare": 0.375},
        "groups": [
          {
            "verdict": "couldnt",
            "reasonKind": "unit failed",
            "reason": "the worker ended with exit code 137",
            "runs": 300,
            "share": 0.375,
            "firstHour": "2026112808",
            "lastHour": "2026112808",
            "examples": [],
            "differences": [],
            "reproduce": ""
          },
          {
            "verdict": "mismatch",
            "reasonKind": "difference",
            "reason": "state /total changed",
            "runs": 12,
            "share": 0.015,
            "firstHour": "2026112807",
            "lastHour": "2026112807",
            "examples": [{"hour": "2026112807", "runId": "r-0001"}],
            "differences": [
              {
                "scope": "state",
                "path": "/total",
                "kind": "changed",
                "recorded": "1080",
                "replayed": "1200",
                "ruleId": null
              }
            ],
            "reproduce": "./gradlew replayRun -Preplay.agent=fixture -Preplay.hour=2026112807 -Preplay.runIds=r-0001"
          }
        ],
        "rules": [
          {
            "id": "bulk-discount",
            "pattern": "state:/total",
            "kind": "expected difference",
            "status": "proposed",
            "reason": "the new path gives no bulk discount",
            "hits": 0,
            "proposedHits": 12
          }
        ],
        "hours": [
          {
            "hour": "2026112807",
            "done": true,
            "failure": null,
            "runs": 500,
            "verdicts": {"match": 488, "mismatch": 12},
            "syncMs": 93000,
            "replayMs": 8200,
            "rawBytes": 5400000,
            "packBytes": 1200000,
            "queries": 11,
            "peakHeapMb": 340
          },
          {
            "hour": "2026112808",
            "done": false,
            "failure": "the worker ended with exit code 137",
            "runs": 300,
            "verdicts": {"couldnt": 300},
            "syncMs": 61000,
            "replayMs": 0,
            "rawBytes": 3200000,
            "packBytes": 800000,
            "queries": 7,
            "peakHeapMb": 0
          }
        ],
        "coverage": {
          "verdict": "no verdict",
          "why": ["the window is 0 full days, at least 3 are needed"],
          "measured": true,
          "classes": 3,
          "lines": 4,
          "coveredLines": 2,
          "gapCount": 2,
          "gaps": [
            {
              "className": "replay.fixture.PricingHandler",
              "sourceFile": "PricingAgent.scala",
              "line": 84,
              "kind": "never run"
            }
          ],
          "files": [
            {
              "path": "replay/fixture/PricingAgent.scala",
              "lines": 4,
              "coveredLines": 2,
              "covered": [81, 83],
              "partlyRun": [82],
              "neverRun": [84],
              "source": ["package replay.fixture", ""]
            }
          ]
        },
        "resources": {
          "series": [
            {
              "key": "processMb",
              "title": "Process memory of all JVMs",
              "unit": "MB",
              "peak": 900.5,
              "gapSeconds": 5.0,
              "points": [{"t": 0.0, "v": 300.25}, {"t": 5.0, "v": 900.5}]
            }
          ]
        },
        "timings": {"wallMs": 171000, "syncMs": 154000, "replayMs": 8200},
        "settings": {"replay.workers": "3", "replay.sync.batchSize": "2000"}
      }"""
    }

    "be read back from what it writes" in {
      decode[Report](report.asJson.spaces2) shouldBe Right(report)
    }

    "fail to read a report with a group of a verdict it does not know, and say where" in {
      val groups = json"""[{"verdict": "maybe"}]"""
      val written = report.asJson.mapObject(_.add(key = "groups", value = groups))

      written.as[Report].left.map(_.getMessage) shouldBe
        Left("DecodingFailure at .groups[0].verdict: unknown verdict 'maybe'")
    }

    "fail to read a report that lacks one of its parts, and say which" in {
      val written = report.asJson.mapObject(_.remove("resources"))

      written.as[Report].left.map(_.getMessage) shouldBe Left("DecodingFailure at .resources: Missing required field")
    }
  }
}

package replay.app.run

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.app.TestData
import replay.app.model.VerdictCounts

class FrameworkReportSpec extends AnyWordSpec with Matchers {

  private def emptyHour(key: String): ReportHour =
    ReportHour(
      hour = key,
      done = true,
      failure = None,
      counts = VerdictCounts.empty,
      syncMs = 0,
      replayMs = 4062,
      rawBytes = 1964007,
      packBytes = 6225148,
      peakHeapMb = 72
    )

  "FrameworkReport.parse" should {
    "read what the pages show of a report of the framework" in {
      FrameworkReport.parse(TestData.reportJson(runs = 2904, mismatch = 151)) shouldBe Right(
        FrameworkReport(
          totals = VerdictCounts(runs = 2904, matched = 2753, expected = 0, mismatch = 151, couldnt = 0),
          groups = Vector(
            ReportGroup(
              verdict = "mismatch",
              reasonKind = "difference",
              reason = "state /total changed",
              runs = 151,
              firstHour = "2026120100",
              lastHour = "2026120100",
              differences = Vector(
                ReportDifference(
                  scope = "state",
                  path = "/total",
                  kind = "changed",
                  recorded = Some("number"),
                  replayed = Some("number"),
                  ruleId = None
                )
              ),
              // Of a run that the framework kept as an example, the App keeps the id.
              runIds = Vector("r-2026120100-000005", "r-2026120100-000012")
            )
          ),
          rules = Vector(
            ReportRule(
              id = "ignore-priced-at",
              pattern = "state:/pricedAt",
              kind = "ignore",
              status = "approved",
              reason = "The new path writes the time of the replay",
              hits = 0,
              proposedHits = 0
            )
          ),
          hours = Vector(
            emptyHour("2026120100").copy(counts =
              VerdictCounts(runs = 2904, matched = 2753, expected = 0, mismatch = 151, couldnt = 0)
            ),
            emptyHour("2026120101"),
            emptyHour("2026120102")
          ),
          coverage = ReportCoverage(
            verdict = "no verdict",
            why = Vector("the window is 0 full days, at least 3 are needed"),
            measured = true,
            classes = 3,
            lines = 16,
            coveredLines = 13,
            gapCount = 3,
            gaps = Vector(
              ReportGap(
                className = "replay.fixture.PricingHandler",
                sourceFile = "PricingAgent.scala",
                line = 84,
                kind = "never run"
              )
            ),
            files = Vector(
              ReportSourceFile(
                path = "replay/fixture/PricingAgent.scala",
                covered = Vector(64, 73, 74),
                partlyRun = Vector(82, 94),
                neverRun = Vector(84),
                source = Vector("package replay.fixture", "")
              )
            )
          ),
          resources = Vector(
            ReportSeries(
              key = "processMb",
              title = "Process memory of all JVMs",
              unit = "MB",
              peak = 545.0,
              gapSeconds = 15.0,
              points = Vector(ReportPoint(t = 0.5, v = 133.0), ReportPoint(t = 5.5, v = 545.0))
            )
          ),
          timings = ReportTimings(wallMs = 49683, syncMs = 0, replayMs = 12186),
          settings = Map("runTimeLimitMs" -> "2000", "workers" -> "2")
        )
      )
    }

    "read a report in which every run is a Match" in {
      val report = FrameworkReport.parse(TestData.reportJson(runs = 40, mismatch = 0))

      report.map(_.groups) shouldBe Right(Vector.empty)
      report.map(_.totals) shouldBe
        Right(VerdictCounts(runs = 40, matched = 40, expected = 0, mismatch = 0, couldnt = 0))
    }

    "refuse a report of another schema version" in {
      val newer = TestData.reportJson(runs = 40, mismatch = 2).replace("\"schemaVersion\": 3", "\"schemaVersion\": 4")

      FrameworkReport.parse(newer) shouldBe Left("has the schema version 4, and the App reads version 3")
    }

    "refuse a report that names no schema version" in {
      FrameworkReport.parse("""{"totals": {"runs": 40, "verdicts": {"match": 40}}}""") shouldBe
        Left("names no schema version")
    }

    "refuse half a file" in {
      FrameworkReport.parse(TestData.reportJson(runs = 40, mismatch = 2).take(300)) shouldBe Left("is not JSON")
    }

    "say where a report has another shape, without a value of the report" in {
      val whole = TestData.reportJson(runs = 40, mismatch = 2)
      val otherType =
        whole.replace("\"reason\": \"state /total changed\"", "\"reason\": {\"text\": \"a-value-of-the-report\"}")
      val noRuns = whole.replace("\"runs\": 2,", "")

      FrameworkReport.parse(otherType) shouldBe Left("has another shape at .groups[0].reason")
      FrameworkReport.parse(noRuns) shouldBe Left("has another shape at .groups[0].runs")
    }
  }
}

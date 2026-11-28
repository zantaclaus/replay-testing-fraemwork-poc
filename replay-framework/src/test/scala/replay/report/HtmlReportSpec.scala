package replay.report

import io.circe.jawn.decode
import java.nio.charset.StandardCharsets
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.ReasonKind
import replay.model.RunRef
import replay.model.Verdict
import scala.util.Using

class HtmlReportSpec extends AnyWordSpec with Matchers {

  private val Placeholder = "/*REPORT_JSON*/"

  private val htmlReport = new HtmlReport
  private val template = Using.resource(getClass.getResourceAsStream("/replay-report-template.html"))(stream =>
    new String(stream.readAllBytes(), StandardCharsets.UTF_8)
  )
  // The page around the data: all of the template before the placeholder, and all of it after.
  private val pageStart = template.substring(0, template.indexOf(Placeholder))
  private val pageEnd = template.substring(template.indexOf(Placeholder) + Placeholder.length)

  private def report(reason: String): Report = Report(
    schemaVersion = Report.SchemaVersion,
    session = "20261128-101500-00ff",
    agent = "agent-a",
    createdAt = "2026-11-28T10:20:00Z",
    window = ReportWindow(from = "2026112810", to = "2026112811", hours = 1, fullDays = 0),
    totals = ReportTotals(runs = 4, verdicts = Map("match" -> 3L, "mismatch" -> 1L), errorShare = 0.0),
    groups = Vector(
      ReportGroup(
        verdict = Verdict.Mismatch,
        reasonKind = ReasonKind.Difference,
        reason = reason,
        runs = 1,
        share = 0.25,
        firstHour = "2026112810",
        lastHour = "2026112810",
        examples = Vector(RunRef(hour = "2026112810", runId = "r-1")),
        differences = Vector.empty,
        reproduce = "./gradlew replayRun -Preplay.agent=agent-a -Preplay.hour=2026112810 -Preplay.runIds=r-1"
      )
    ),
    rules = Vector.empty,
    hours = Vector.empty,
    coverage = ReportCoverage(
      verdict = "no verdict",
      why = Vector("coverage was not measured"),
      measured = false,
      classes = 0,
      lines = 0,
      coveredLines = 0,
      gapCount = 0,
      gaps = Vector.empty,
      files = Vector.empty
    ),
    resources = ReportResources(Vector.empty),
    timings = ReportTimings(wallMs = 1200, syncMs = 400, replayMs = 700),
    settings = Map("workers" -> "2")
  )

  private def render(report: Report): String = htmlReport.render(report).fold(error => fail(error.message), identity)

  // What the page holds where the template had the placeholder.
  private def data(page: String): String = page.stripPrefix(pageStart).stripSuffix(pageEnd)

  "HtmlReport" should {
    "put the report into the template as JSON, in place of the placeholder" in {
      val plain = report(reason = "state /total changed")
      val page = render(plain)

      (page.startsWith(pageStart), page.endsWith(pageEnd)) shouldBe ((true, true))
      decode[Report](data(page)) shouldBe Right(plain)
      page should not include Placeholder
    }

    "keep a '<' in the data from closing the script element that holds it" in {
      val hostile = report(reason = "</script><script>alert(1)</script>")
      val page = render(hostile)

      data(page) should not include "<"
      decode[Report](data(page)) shouldBe Right(hostile)
    }
  }
}

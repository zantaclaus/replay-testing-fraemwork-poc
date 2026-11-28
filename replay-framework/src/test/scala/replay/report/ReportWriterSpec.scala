package replay.report

import io.circe.jawn.decode
import java.nio.file.Files
import java.nio.file.Path
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.ReplayError
import replay.store.DataLayout

class ReportWriterSpec extends AnyWordSpec with Matchers {

  private val Session = "20261128-101500-00ff"

  private val report = Report(
    schemaVersion = Report.SchemaVersion,
    session = Session,
    agent = "agent-a",
    createdAt = "2026-11-28T10:20:00Z",
    window = ReportWindow(from = "2026112810", to = "2026112811", hours = 1, fullDays = 0),
    totals = ReportTotals(runs = 4, verdicts = Map("match" -> 4L), errorShare = 0.0),
    groups = Vector.empty,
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

  // A writer whose report folder is `directory`, and whose page is whatever `page` says.
  private def writer(directory: Path, page: Either[ReplayError, String]): ReportWriter = {
    val dataLayout = mock(classOf[DataLayout])
    val markdownReport = mock(classOf[MarkdownReport])
    val htmlReport = mock(classOf[HtmlReport])
    doReturn(directory).when(dataLayout).reportDirectory(Session)
    doReturn("# Replay report: agent-a\n").when(markdownReport).render(report)
    doReturn(page).when(htmlReport).render(report)
    new ReportWriter(dataLayout = dataLayout, markdownReport = markdownReport, htmlReport = htmlReport)
  }

  "ReportWriter" should {
    "write the report as JSON, Markdown and HTML into the folder of the session" in {
      val directory = Files.createTempDirectory("replay-report-writer-spec").resolve("reports").resolve(Session)

      writer(directory = directory, page = Right("<html>the page</html>")).write(report) shouldBe Right(directory)

      decode[Report](Files.readString(directory.resolve("report.json"))) shouldBe Right(report)
      Files.readString(directory.resolve("report.md")) shouldBe "# Replay report: agent-a\n"
      Files.readString(directory.resolve("report.html")) shouldBe "<html>the page</html>"
    }

    "write nothing when the page cannot be made" in {
      val directory = Files.createTempDirectory("replay-report-writer-spec").resolve(Session)
      val noTemplate = ReplayError.Fatal("the report template is missing: java.lang.NullPointerException")

      writer(directory = directory, page = Left(noTemplate)).write(report) shouldBe Left(noTemplate)

      Files.exists(directory) shouldBe false
    }

    "say that the report cannot be written when its folder cannot be made" in {
      val notAFolder = Files.createTempFile("replay-report-writer-spec", ".txt")

      writer(directory = notAFolder.resolve(Session), page = Right("<html>the page</html>")).write(report) match {
        case Left(error: ReplayError.Io) => error.message should startWith("cannot write the report: ")
        case other => fail(s"expected an I/O error, got $other")
      }
    }
  }
}

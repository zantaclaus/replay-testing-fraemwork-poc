package replay.report

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.syntax.EncoderOps
import java.nio.file.Files
import java.nio.file.Path
import replay.model.ReplayError
import replay.store.DataLayout
import scala.util.Try

@Singleton
class ReportWriter @Inject() (dataLayout: DataLayout, markdownReport: MarkdownReport, htmlReport: HtmlReport) {

  // Returns the folder that holds report.json, report.md and report.html. It is next to the code, in a folder
  // that git ignores (S1). A report holds only what the allowlist lets through (S2).
  def write(report: Report): Either[ReplayError, Path] =
    htmlReport.render(report).flatMap { page =>
      Try {
        val directory = dataLayout.reportDirectory(report.session)
        Files.createDirectories(directory)
        Files.writeString(directory.resolve(DataLayout.ReportFile), report.asJson.spaces2)
        Files.writeString(directory.resolve("report.md"), markdownReport.render(report))
        Files.writeString(directory.resolve("report.html"), page)
        directory
      }.toEither.left.map(error => ReplayError.Io(s"cannot write the report: $error"))
    }
}

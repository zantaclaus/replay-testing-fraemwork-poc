package replay.report

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.syntax.EncoderOps
import java.nio.charset.StandardCharsets
import replay.model.ReplayError
import scala.util.Try
import scala.util.Using

// A self-contained page: the report JSON is embedded, and the page uses no network (R8).
@Singleton
class HtmlReport @Inject() () {

  private val Template = "/replay-report-template.html"
  private val Placeholder = "/*REPORT_JSON*/"

  def render(report: Report): Either[ReplayError, String] =
    Try(Using.resource(getClass.getResourceAsStream(Template))(stream =>
      new String(stream.readAllBytes(), StandardCharsets.UTF_8)
    )).toEither.left
      .map(error => ReplayError.Fatal(s"the report template is missing: $error"))
      // "<" is escaped so that no recorded text can close the script element that holds the data.
      .map(_.replace(Placeholder, report.asJson.noSpaces.replace("<", "\\u003c")))
}

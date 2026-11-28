package replay.session

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.jawn.decode
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import replay.model.HourId
import replay.model.ReplayError
import replay.model.RunResult
import replay.model.UnitSummary
import replay.store.DataLayout
import scala.io.Source
import scala.util.Try
import scala.util.Using

// Reads the per-run results of one hour of a session back from results.jsonl.gz.
@Singleton
class ResultsReader @Inject() (dataLayout: DataLayout) {

  def exists(session: String, hour: HourId): Boolean = Files.isRegularFile(file(session = session, hour = hour))

  def read(session: String, hour: HourId): Either[ReplayError, Vector[RunResult]] =
    Using(Source.fromInputStream(
      new GZIPInputStream(Files.newInputStream(file(session = session, hour = hour))),
      "UTF-8"
    )) {
      lines => lines.getLines().flatMap(line => decode[RunResult](line).toOption).toVector
    }.toEither.left.map(error =>
      ReplayError.Io(s"cannot read the results of hour ${hour.key} in session $session: $error")
    )

  // What the replay worker of this hour reported, when it finished.
  def summary(session: String, hour: HourId): Option[UnitSummary] =
    Try(Files.readString(dataLayout.unitDirectory(session = session, hour = hour).resolve(DataLayout.UnitFile))).toOption
      .flatMap(text => decode[UnitSummary](text).toOption)

  private def file(session: String, hour: HourId): Path =
    dataLayout.unitDirectory(session = session, hour = hour).resolve(DataLayout.ResultsFile)
}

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
    Using.Manager { use =>
      // The file is opened on its own, so that it is closed also when it turns out not to be gzip.
      val bytes = use(Files.newInputStream(file(session = session, hour = hour)))
      val lines = use(Source.fromInputStream(new GZIPInputStream(bytes), "UTF-8"))
      lines.getLines().map(line => decode[RunResult](line).toOption).toVector
    }.toEither.left
      .map(error => s"$error")
      .flatMap { results =>
        // A line that cannot be read must not look like a run that was never replayed.
        val unreadable = results.indexWhere(_.isEmpty)
        if (unreadable >= 0) Left(s"line ${unreadable + 1} is not a result") else Right(results.flatten)
      }
      .left
      .map(problem => ReplayError.Io(s"cannot read the results of hour ${hour.key} in session $session: $problem"))

  // True when the hour was already in the store when the session needed it. A session that pulled the hour
  // itself has the log of its sync worker.
  def fromStore(session: String, hour: HourId): Boolean =
    Files.notExists(dataLayout.stepLog(session = session, hour = hour, step = Scheduler.SyncStep))

  // What the replay worker of this hour reported, when it finished.
  def summary(session: String, hour: HourId): Option[UnitSummary] =
    Try(Files.readString(dataLayout.unitDirectory(session = session, hour = hour).resolve(DataLayout.UnitFile))).toOption
      .flatMap(text => decode[UnitSummary](text).toOption)

  private def file(session: String, hour: HourId): Path =
    dataLayout.unitDirectory(session = session, hour = hour).resolve(DataLayout.ResultsFile)
}

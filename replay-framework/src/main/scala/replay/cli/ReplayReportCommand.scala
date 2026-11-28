package replay.cli

import cats.data.EitherT
import com.google.inject.Inject
import io.circe.jawn.decode
import java.nio.file.Files
import replay.config.ReplayOptions
import replay.logging.Logging
import replay.model.HourId
import replay.model.ReplayError
import replay.precheck.Prechecks
import replay.report.HourOutcome
import replay.report.Report
import replay.session.ResultsReader
import replay.session.SessionReporter
import replay.session.SessionStore
import replay.store.DataLayout
import replay.store.PackReader
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.util.Try

// Writes the reports of a session again from what its workers left on disk. Nothing is pulled or replayed.
class ReplayReportCommand @Inject() (
    replayOptions: ReplayOptions,
    dataLayout: DataLayout,
    prechecks: Prechecks,
    sessionStore: SessionStore,
    resultsReader: ResultsReader,
    packReader: PackReader,
    sessionReporter: SessionReporter
)(implicit executionContext: ExecutionContext)
    extends Command
    with Logging {

  private val Latest = "latest"

  override def run(): EitherT[Future, ReplayError, Unit] =
    EitherT.fromEither[Future] {
      for {
        _ <- prechecks.storeEnvironment()
        state <- sessionStore.load(replayOptions.get("session").getOrElse(Latest))
        hours <- state.hours.foldLeft[Either[String, Vector[HourId]]](Right(Vector.empty)) { (parsed, key) =>
          parsed.flatMap(known => HourId.parse(key).map(known :+ _))
        }.left.map(ReplayError.Fatal(_))
        // Every hour that ended is in the report, a failed one too. An hour that never started has no summary.
        // The store may have lost a pack since: that is fine.
        outcomes = hours.flatMap { hour =>
          resultsReader.summary(session = state.session, hour = hour).map { summary =>
            HourOutcome(
              hour = hour,
              summary = summary,
              manifest = packReader.manifest(dataLayout.packDirectory(hour)).toOption,
              fromStore = resultsReader.fromStore(session = state.session, hour = hour)
            )
          }
        }
        written <- sessionReporter.write(
          state = state,
          hours = outcomes.map(_.hour),
          outcomes = outcomes,
          wallMs = earlierWallMs(state.session)
        )
      } yield log.info(
        s"report      session ${state.session} · ${outcomes.size} of ${hours.size} hours · ${written._2}/report.html"
      )
    }

  // The wall time of the session is only known from its first report.
  private def earlierWallMs(session: String): Long =
    Try(Files.readString(dataLayout.reportDirectory(session).resolve(DataLayout.ReportFile))).toOption
      .flatMap(text => decode[Report](text).toOption)
      .filter(_.schemaVersion == Report.SchemaVersion)
      .fold(0L)(_.timings.wallMs)
}

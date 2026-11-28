package replay.cli

import cats.data.EitherT
import com.google.inject.Inject
import replay.config.ReplayOptions
import replay.logging.Logging
import replay.model.ReplayError
import replay.precheck.Prechecks
import replay.store.Cleaned
import replay.store.Janitor
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

// R15: deletes on request. Without an option it only removes what is old, as every command does when it starts.
class ReplayCleanCommand @Inject() (
    replayOptions: ReplayOptions,
    prechecks: Prechecks,
    janitor: Janitor
)(implicit executionContext: ExecutionContext)
    extends Command
    with Logging {

  private val SessionId = "[A-Za-z0-9-]+".r
  private val BytesPerGb = 1024.0 * 1024 * 1024

  override def run(): EitherT[Future, ReplayError, Unit] =
    EitherT.fromEither[Future] {
      for {
        _ <- prechecks.storeEnvironment()
        cleaned <- clean()
      } yield log.info(
        f"cleaned     ${cleaned.sessions}%d sessions · ${cleaned.packs}%d packs · ${cleaned.stagingFolders}%d staging folders · " +
          f"${cleaned.bytes / BytesPerGb}%.2f GB freed · the store now holds ${janitor.storeBytes / BytesPerGb}%.2f GB"
      )
    }

  private def clean(): Either[ReplayError, Cleaned] =
    if (replayOptions.flag("all")) Right(janitor.deleteSessions().plus(janitor.deleteStore()))
    else if (replayOptions.flag("sessions")) Right(janitor.deleteSessions())
    else if (replayOptions.flag("store")) Right(janitor.deleteStore())
    else
      replayOptions.get("session") match {
        // A session id is only ever a folder name. Anything else could point outside the data root.
        case Some(session) if SessionId.matches(session) => Right(janitor.deleteSession(session))
        case Some(session) => Left(ReplayError.Setup(s"'$session' is not a session id"))
        case None => Right(janitor.sweep())
      }
}

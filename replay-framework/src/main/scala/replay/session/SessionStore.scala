package replay.session

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.jawn.decode
import io.circe.syntax.EncoderOps
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ThreadLocalRandom
import replay.config.ReplaySettings
import replay.model.ReplayError
import replay.store.DataLayout
import scala.jdk.CollectionConverters._
import scala.util.Try
import scala.util.Using

@Singleton
class SessionStore @Inject() (dataLayout: DataLayout, replaySettings: ReplaySettings) {

  private val Stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
  private val Latest = "latest"

  def newId(): String =
    f"${LocalDateTime.now(replaySettings.productionZone).format(Stamp)}-${ThreadLocalRandom.current().nextInt(0x10000)}%04x"

  def save(state: SessionState): Either[ReplayError, Unit] =
    Try {
      val directory = dataLayout.sessionDirectory(state.session)
      Files.createDirectories(directory)
      Files.writeString(directory.resolve(DataLayout.SessionFile), state.asJson.spaces2)
      ()
    }.toEither.left.map(error => ReplayError.Io(s"cannot write the session state: $error"))

  def load(idOrLatest: String): Either[ReplayError, SessionState] =
    resolve(idOrLatest).flatMap { id =>
      Try(Files.readString(dataLayout.sessionDirectory(id).resolve(DataLayout.SessionFile))).toEither.left
        .map(error => s"$error")
        .flatMap(text => decode[SessionState](text).left.map(_.getMessage))
        .left
        .map(problem => ReplayError.ResumeRefused(s"session '$id' cannot be read: $problem"))
    }

  private def resolve(idOrLatest: String): Either[ReplayError, String] =
    if (idOrLatest == Latest)
      Using(Files.list(dataLayout.sessionsRoot))(
        _.iterator().asScala.map(_.getFileName.toString).filter(_.headOption.exists(_.isDigit)).toVector
          .sorted.lastOption
      ).toOption.flatten
        .toRight(ReplayError.ResumeRefused("there is no earlier session"))
    else Right(idOrLatest)
}

object SessionStore {
  // replayRun and replaySync keep their logs in a folder of their own. Neither is a session that can be resumed
  // or compared: a session id starts with its date.
  val AdhocPrefix = "run-"
  val SyncPrefix = "sync-"
}

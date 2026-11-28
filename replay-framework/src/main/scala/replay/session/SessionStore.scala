package replay.session

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.jawn.decode
import io.circe.syntax.EncoderOps
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom
import replay.adapter.ReplayAdapter
import replay.config.ReplaySettings
import replay.model.ReplayError
import replay.store.DataLayout
import scala.jdk.CollectionConverters._
import scala.util.Try
import scala.util.Using

@Singleton
class SessionStore @Inject() (dataLayout: DataLayout, replaySettings: ReplaySettings, replayAdapter: ReplayAdapter) {

  private val Stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
  private val Latest = "latest"

  def newId(): String =
    "%s-%04x".formatLocal(
      Locale.ROOT,
      LocalDateTime.now(replaySettings.productionZone).format(Stamp),
      ThreadLocalRandom.current().nextInt(0x10000)
    )

  def save(state: SessionState): Either[ReplayError, Unit] =
    Try {
      val directory = dataLayout.sessionDirectory(state.session)
      Files.createDirectories(directory)
      Files.writeString(directory.resolve(DataLayout.SessionFile), state.asJson.spaces2)
      ()
    }.toEither.left.map(error => ReplayError.Io(s"cannot write the session state: $error"))

  // The session with this id, or with "latest" the newest session of this agent.
  def load(idOrLatest: String): Either[ReplayError, SessionState] =
    if (idOrLatest == Latest)
      ownSessions.sortBy(state => (state.startedAt, state.session)).lastOption
        .toRight(ReplayError.Setup(s"there is no earlier session of agent '${replayAdapter.name}'"))
    else
      read(idOrLatest).flatMap { state =>
        if (state.agent == replayAdapter.name) Right(state)
        else
          Left(
            ReplayError.Setup(
              s"session '$idOrLatest' belongs to agent '${state.agent}', not to '${replayAdapter.name}'"
            )
          )
      }

  private def read(id: String): Either[ReplayError, SessionState] =
    Try(Files.readString(dataLayout.sessionDirectory(id).resolve(DataLayout.SessionFile))).toEither.left
      .map(error => s"$error")
      .flatMap(text => decode[SessionState](text).left.map(_.getMessage))
      .left
      .map(problem => s"session '$id' cannot be read: $problem")
      .flatMap { state =>
        if (state.schemaVersion == SessionState.SchemaVersion) Right(state)
        else
          Left(
            s"session '$id' cannot be read: it was written with schema version ${state.schemaVersion}, " +
              s"this tool reads version ${SessionState.SchemaVersion}"
          )
      }
      .left
      .map(ReplayError.Setup(_))

  // All agents share the sessions folder, and the ids of two sessions of the same second sort by chance.
  // So the sessions are read: the agent and the time a session started are in its state.
  private def ownSessions: Vector[SessionState] =
    Using(Files.list(dataLayout.sessionsRoot))(
      _.iterator().asScala.map(_.getFileName.toString).filter(_.headOption.exists(_.isDigit)).toVector
    ).getOrElse(Vector.empty).flatMap(id => read(id).toOption).filter(_.agent == replayAdapter.name)
}

object SessionStore {
  // replayRun and replaySync keep their logs in a folder of their own. Neither is a session that can be resumed
  // or compared: a session id starts with its date.
  val AdhocPrefix = "run-"
  val SyncPrefix = "sync-"
}

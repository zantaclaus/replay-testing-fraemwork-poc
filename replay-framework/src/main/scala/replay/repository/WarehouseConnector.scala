package replay.repository

import com.google.inject.Inject
import com.google.inject.Singleton
import java.sql.Connection
import java.sql.DriverManager
import java.util.concurrent.ConcurrentLinkedQueue
import replay.config.Environment
import replay.config.ReplaySettings
import replay.model.NoPrint
import replay.model.ReplayError
import scala.util.Try

trait WarehouseConnector {

  // Settings and login are present and allowed. It opens no connection.
  def check(): Either[ReplayError, Unit]

  def borrow(): Either[ReplayError, Connection]

  def giveBack(connection: Connection, usable: Boolean): Unit
}

// S3: the warehouse login comes from two environment variables and from nowhere else.
@Singleton
class EnvWarehouseConnector @Inject() (replaySettings: ReplaySettings, environment: Environment)
    extends WarehouseConnector {

  private val CredentialsInUrl = "(?i).*([?&;](user|username|password|pwd)=|://[^/@]+@).*".r
  private val ValidSeconds = 2

  // A connection is reused by the next query of this JVM. A worker runs its queries one after another,
  // so it holds one connection. The pre-check holds at most maxConcurrentQueries.
  private val idle = new ConcurrentLinkedQueue[Connection]()

  override def check(): Either[ReplayError, Unit] = login().map(_ => ())

  override def borrow(): Either[ReplayError, Connection] =
    login().flatMap { case (user, password) =>
      Try {
        Option(idle.poll()).filter(_.isValid(ValidSeconds)).getOrElse {
          val opened = DriverManager.getConnection(replaySettings.warehouse.url, user, password.reveal)
          opened.setReadOnly(true)
          opened
        }
      }.toEither.left.map(error => ReplayError.Io(s"cannot connect to the warehouse: ${error.getMessage}"))
    }

  override def giveBack(connection: Connection, usable: Boolean): Unit =
    if (usable) {
      idle.offer(connection)
      ()
    } else {
      Try(connection.close())
      ()
    }

  private def login(): Either[ReplayError, (String, NoPrint[String])] = {
    val url = replaySettings.warehouse.url
    val found = for {
      user <- environment.get(EnvWarehouseConnector.UserVariable)
      password <- environment.get(EnvWarehouseConnector.PasswordVariable)
    } yield user -> NoPrint(password)
    if (url.isEmpty) Left(ReplayError.Setup("replay.warehouse.url is not set"))
    else if (CredentialsInUrl.matches(url))
      Left(ReplayError.Setup("replay.warehouse.url must not hold a login. The login comes from the environment only"))
    else
      found.toRight(
        ReplayError.Setup(
          s"the warehouse login is missing: set ${EnvWarehouseConnector.UserVariable} and ${EnvWarehouseConnector.PasswordVariable}"
        )
      )
  }
}

object EnvWarehouseConnector {
  val UserVariable = "REPLAY_WAREHOUSE_USER"
  val PasswordVariable = "REPLAY_WAREHOUSE_PASSWORD"
}

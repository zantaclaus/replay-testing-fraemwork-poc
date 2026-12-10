package replay.app.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import java.sql.Connection
import javax.sql.DataSource
import org.flywaydb.core.Flyway
import scala.util.Using

// The App's own database, through plain JDBC. Another database needs another URL and its driver, nothing else.
final class Database(dataSource: DataSource, close: () => Unit) {

  // Brings the tables to the newest version. The steps are the files in src/main/resources/db/migration.
  def migrate(): Unit = {
    Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate()
    ()
  }

  def withConnection[A](work: Connection => A): A = Using.resource(dataSource.getConnection)(work)

  def stop(): Unit = close()
}

object Database {
  val UserVariable = "REPLAY_APP_DB_USER"
  val PasswordVariable = "REPLAY_APP_DB_PASSWORD"

  // The login of the demo database, when the environment gives none. It opens a local file and nothing else.
  private val DemoUser = "sa"
  private val PoolSize = 4

  // The login comes from the environment only, never from a setting or from the URL.
  def open(url: String, environment: Map[String, String]): Database = {
    val settings = new HikariConfig()
    settings.setJdbcUrl(url)
    settings.setUsername(environment.getOrElse(UserVariable, DemoUser))
    settings.setPassword(environment.getOrElse(PasswordVariable, ""))
    settings.setMaximumPoolSize(PoolSize)
    settings.setPoolName("replay-app-db")
    val pool = new HikariDataSource(settings)
    new Database(dataSource = pool, close = () => pool.close())
  }
}

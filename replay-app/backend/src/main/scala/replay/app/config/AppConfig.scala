package replay.app.config

import com.typesafe.config.Config
import com.typesafe.config.ConfigFactory
import java.nio.file.Path
import java.nio.file.Paths
import java.time.ZoneId
import scala.jdk.CollectionConverters._
import scala.util.Try

// Every setting of the App is one field here, and one key in reference.conf.
final case class AppConfig(
    host: String,
    port: Int,
    home: Path,
    imagesRoot: Path,
    runtimeLib: Path,
    staticDir: Option[Path],
    userName: String,
    databaseUrl: String,
    productionZone: ZoneId,
    heapMb: Int,
    replayOptions: Map[String, String]
) {
  // The data root of the framework: the pulled recorded runs and the results of every replay.
  def dataRoot: Path = home.resolve("data")

  // One folder for each replay: its logs and its report.
  def replaysRoot: Path = home.resolve("replays")

  def replayDirectory(id: String): Path = replaysRoot.resolve(id)

  def reportRoot(id: String): Path = replayDirectory(id).resolve("report")
}

object AppConfig {

  // The width of the column `started_by`.
  val MaxUserNameLength = 200

  def load(): Either[String, AppConfig] = from(ConfigFactory.load())

  def from(config: Config): Either[String, AppConfig] =
    Try(read(config.getConfig("replayApp"))).toEither.left.map(error => s"bad settings: ${error.getMessage}")

  private def read(config: Config): AppConfig =
    AppConfig(
      host = config.getString("host"),
      port = config.getInt("port"),
      home = folder(config.getString("home")),
      imagesRoot = folder(config.getString("imagesRoot")),
      runtimeLib = folder(config.getString("runtimeLib")),
      staticDir = Some(config.getString("staticDir")).filter(_.nonEmpty).map(folder),
      userName = userName(config.getString("user.name")),
      databaseUrl = config.getString("database.url"),
      productionZone = ZoneId.of(config.getString("replay.productionZone")),
      heapMb = config.getInt("replay.heapMb"),
      // mock.runsPerHour is one option with a dot in its name: the entries of a config are flat paths already.
      replayOptions = config.getConfig("replay.options").entrySet().asScala.toVector.map { entry =>
        entry.getKey -> entry.getValue.unwrapped().toString
      }.toMap
    )

  private def folder(path: String): Path = Paths.get(path).toAbsolutePath.normalize

  // The name is shown on the pages and saved with every replay, so it must be there and fit its column.
  private def userName(name: String): String =
    name.trim match {
      case "" => throw new IllegalArgumentException("user.name must not be empty")
      case long if long.length > MaxUserNameLength =>
        throw new IllegalArgumentException(s"user.name must have $MaxUserNameLength characters at most")
      case good => good
    }
}

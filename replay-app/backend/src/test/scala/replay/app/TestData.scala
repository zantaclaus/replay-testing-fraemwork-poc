package replay.app

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Comparator
import java.util.UUID
import java.util.jar.JarOutputStream
import java.util.zip.ZipEntry
import replay.app.config.AppConfig
import replay.app.db.Database
import replay.app.model.ImageRef
import replay.app.model.Replay
import replay.app.model.ReplayState
import replay.app.model.ReplayWindow
import scala.util.Using

// What several specs need: a database in memory, folders that are deleted again, and a replay to start from.
object TestData {

  // A new, empty database for each call. It lives in memory until its pool is closed.
  def database(): Database = {
    val database = Database.open(url = s"jdbc:h2:mem:${UUID.randomUUID()};DB_CLOSE_DELAY=-1", environment = Map.empty)
    database.migrate()
    database
  }

  def withFolder[A](work: Path => A): A = {
    val folder = Files.createTempDirectory("replay-app-spec")
    try work(folder)
    finally Using.resource(Files.walk(folder))(_.sorted(Comparator.reverseOrder[Path]()).forEach(Files.delete(_)))
  }

  def write(file: Path, text: String): Path = {
    Files.createDirectories(file.getParent)
    Files.writeString(file, text, StandardCharsets.UTF_8)
  }

  // A jar with one small entry. Its content decides the digest of an image.
  def jar(file: Path, content: String): Path = {
    Files.createDirectories(file.getParent)
    Using.resource(new JarOutputStream(Files.newOutputStream(file))) { jar =>
      jar.putNextEntry(new ZipEntry("content.txt"))
      jar.write(content.getBytes(StandardCharsets.UTF_8))
      jar.closeEntry()
    }
    file
  }

  // One image folder of the stand-in registry.
  def imageFolder(root: Path, folder: String, repository: String, tag: String, jarContent: String): Path = {
    val image = root.resolve(folder)
    write(image.resolve("image.json"), s"""{"repository": "$repository", "tag": "$tag"}""")
    jar(file = image.resolve("lib").resolve("handlers.jar"), content = jarContent)
    image
  }

  // The settings of an App whose folders are all under `home`. The folder of the framework jars holds one jar.
  def config(home: Path): AppConfig = {
    jar(file = home.resolve("runtime").resolve("framework.jar"), content = "framework")
    AppConfig(
      host = "127.0.0.1",
      port = 0,
      home = home,
      imagesRoot = home.resolve("images"),
      runtimeLib = home.resolve("runtime"),
      staticDir = None,
      userName = User,
      databaseUrl = "",
      productionZone = ZoneId.of("UTC"),
      heapMb = 256,
      replayOptions = Map("source" -> "synthetic")
    )
  }

  // A made-up user, the one of the sample data of the design.
  val User = "Alex Tan"

  val image: ImageRef = ImageRef(repository = "demo/task-service", tag = "demo-1", digest = "sha256:" + "ab" * 32)

  val window: ReplayWindow =
    ReplayWindow(from = LocalDateTime.parse("2026-12-01T00:00"), to = LocalDateTime.parse("2026-12-01T03:00"))

  def replay(id: String, createdAt: Instant = Instant.parse("2026-12-10T10:00:00Z")): Replay =
    Replay(
      id = id,
      image = image,
      handler = "fixture",
      window = window,
      state = ReplayState.Queued,
      failure = None,
      startedBy = Some(User),
      createdAt = createdAt,
      startedAt = None,
      finishedAt = None,
      hoursPresent = None,
      totals = None
    )
}

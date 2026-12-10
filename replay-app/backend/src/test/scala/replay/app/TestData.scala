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

  // A report as the framework writes it: replay.report.Report, schema version 3. The numbers are made up.
  // It covers the three hours of `window`. Every run is in the first hour, and every run is a Match apart from
  // the `mismatch` runs of one group. The fields that the App does not read are there too, like in a real report.
  def reportJson(runs: Long, mismatch: Long): String = {
    val group =
      s"""{"verdict": "mismatch", "reasonKind": "difference", "reason": "state /total changed", "runs": $mismatch,
         |  "share": ${if (runs > 0) mismatch.toDouble / runs
        else 0.0}, "firstHour": "2026120100", "lastHour": "2026120100",
         |  "examples": [{"hour": "2026120100", "runId": "r-2026120100-000005"},
         |    {"hour": "2026120100", "runId": "r-2026120100-000012"}],
         |  "differences": [{"scope": "state", "path": "/total", "kind": "changed", "recorded": "number",
         |    "replayed": "number", "ruleId": null}],
         |  "reproduce": "./gradlew replayRun -Preplay.agent=fixture -Preplay.hour=2026120100"}""".stripMargin
    def hour(key: String, hourRuns: Long, hourMismatch: Long): String =
      s"""{"hour": "$key", "done": true, "failure": null, "runs": $hourRuns,
         |  "verdicts": {"match": ${hourRuns - hourMismatch}, "mismatch": $hourMismatch},
         |  "syncMs": 0, "replayMs": 4062, "rawBytes": 1964007, "packBytes": 6225148, "queries": 4, "peakHeapMb": 72}""".stripMargin
    s"""{"schemaVersion": 3, "session": "20261210-164814-2a25", "agent": "fixture",
       |"createdAt": "2026-12-10T16:50:00.123Z",
       |"window": {"from": "2026120100", "to": "2026120103", "hours": 3, "fullDays": 0},
       |"totals": {"runs": $runs, "verdicts": {"match": ${runs - mismatch}, "mismatch": $mismatch}, "errorShare": 0.0},
       |"groups": [${if (mismatch > 0) group else ""}],
       |"rules": [{"id": "ignore-priced-at", "pattern": "state:/pricedAt", "kind": "ignore", "status": "approved",
       |  "reason": "The new path writes the time of the replay", "hits": 0, "proposedHits": 0}],
       |"hours": [${hour("2026120100", runs, mismatch)},
       |  ${hour("2026120101", 0, 0)},
       |  ${hour("2026120102", 0, 0)}],
       |"coverage": {"verdict": "no verdict", "why": ["the window is 0 full days, at least 3 are needed"],
       |  "measured": true, "classes": 3, "lines": 16, "coveredLines": 13, "gapCount": 3,
       |  "gaps": [{"className": "replay.fixture.PricingHandler", "sourceFile": "PricingAgent.scala", "line": 84,
       |    "kind": "never run"}],
       |  "files": [{"path": "replay/fixture/PricingAgent.scala", "lines": 16, "coveredLines": 13,
       |    "covered": [64, 73, 74], "partlyRun": [82, 94], "neverRun": [84],
       |    "source": ["package replay.fixture", ""]}]},
       |"resources": {"series": [{"key": "processMb", "title": "Process memory of all JVMs", "unit": "MB",
       |  "peak": 545.0, "gapSeconds": 15.0, "points": [{"t": 0.5, "v": 133.0}, {"t": 5.5, "v": 545.0}]}]},
       |"timings": {"wallMs": 49683, "syncMs": 0, "replayMs": 12186},
       |"settings": {"runTimeLimitMs": "2000", "workers": "2"}}""".stripMargin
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

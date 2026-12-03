package replay.config

import com.typesafe.config.Config
import com.typesafe.config.ConfigFactory
import java.nio.file.Paths
import java.time.ZoneId
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.ReplayError

class ReplaySettingsSpec extends AnyWordSpec with Matchers {

  private val workingDirectory = Paths.get("").toAbsolutePath
  private val home = Paths.get(System.getProperty("user.home")).toAbsolutePath.normalize

  // The number of workers is given, because its default depends on the cores of the machine.
  private val threeWorkers = Map("workers" -> "3")

  private val defaults = ReplaySettings(
    productionZone = ZoneId.of("UTC"),
    dataRoot = home.resolve("replay-data"),
    reportRoot = workingDirectory.resolve("build/reports/replay"),
    maxConcurrentQueries = 4,
    batchSize = 2000,
    workers = 3,
    heapMb = 1024,
    runTimeLimitMs = 2000L,
    storeMaxGb = 200L,
    retainPacks = true,
    gzipLevel = 6,
    sourceKind = "synthetic",
    maskTokens = Set("***"),
    maxDifferencesPerRun = 20,
    boundarySuffixes = Vector("Client", "Proxy", "Repository"),
    maxRunIdsPerGroup = 1000,
    maxCoverageGaps = 500,
    coverageEnabled = true,
    sourceRoots = Vector(workingDirectory.resolve("src/main/scala"), workingDirectory.resolve("src/main/java")),
    resourceIntervalMs = 5000L,
    workerHeapIntervalMs = 2000L,
    cleanupSessionDays = 7L,
    cleanupPackDays = 7L,
    progress = ProgressSettings(
      intervalSeconds = 30,
      workerIntervalMs = 2000L,
      stalledAfterSeconds = 120,
      slowBelow = 0.5,
      bars = false
    ),
    warehouse = WarehouseSettings(
      url = "",
      taskTable = "task_rows",
      callTable = "dependency_calls",
      streamRows = true,
      queryTimeoutSeconds = 600
    ),
    mock = MockSettings(
      seed = 42L,
      runsPerHour = 21000,
      payloadKb = 54,
      sourceModel = SourceModelSettings(
        fixedMs = 8300.0,
        perRunMs = 4.2,
        countMs = 500.0,
        contention = Vector(1.0, 1.41, 1.78, 2.09),
        drift = 1.0,
        timeScale = 0.0,
        maxConcurrentQueries = 4,
        stallHour = "",
        stallAfterRuns = 0,
        stallSeconds = 0
      )
    )
  )

  private def load(
      options: Map[String, String],
      adapterSettings: Config = ConfigFactory.empty()
  ): Either[ReplayError, ReplaySettings] =
    ReplaySettings.load(options = ReplayOptions(threeWorkers ++ options), adapterSettings = adapterSettings)

  "ReplaySettings" should {
    "read the defaults of reference.conf, with folders made absolute" in {
      load(options = Map.empty) shouldBe Right(defaults)
    }

    "let an adapter setting win over a default, and an option over both" in {
      val adapterSettings = ConfigFactory.parseString(
        """replay {
          |  sync.batchSize = 500
          |  runTimeLimitMs = 900
          |  compare.maskTokens = ["***", "<masked>"]
          |}""".stripMargin
      )

      load(options = Map("batchSize" -> "250"), adapterSettings = adapterSettings) shouldBe Right(
        defaults.copy(batchSize = 250, runTimeLimitMs = 900L, maskTokens = Set("***", "<masked>"))
      )
    }

    "read an option by its short name or by the path of its setting" in {
      val options = Map(
        "warehouseQueries" -> "2",
        "mock.sourceModel.maxConcurrentQueries" -> "6",
        "cleanup.sessionDays" -> "3",
        "cleanup.packDays" -> "5",
        "storeMaxGb" -> "50",
        "source" -> "jdbc",
        "coverage" -> "false",
        "warehouse.url" -> "jdbc:mysql://warehouse.example:9030/analytics"
      )

      load(options = options) shouldBe Right(
        defaults.copy(
          maxConcurrentQueries = 2,
          storeMaxGb = 50L,
          sourceKind = "jdbc",
          coverageEnabled = false,
          cleanupSessionDays = 3L,
          cleanupPackDays = 5L,
          warehouse = defaults.warehouse.copy(url = "jdbc:mysql://warehouse.example:9030/analytics"),
          mock = defaults.mock.copy(sourceModel = defaults.mock.sourceModel.copy(maxConcurrentQueries = 6))
        )
      )
    }

    "ignore an option that steers a command" in {
      load(options = Map("agent" -> "sample", "days" -> "14", "dryRun" -> "true")) shouldBe Right(defaults)
    }

    "start a relative folder at the working directory and tidy it up" in {
      val options = Map(
        "dataRoot" -> "data/../replay-data",
        "reportRoot" -> "/work/agent/build/./reports/replay",
        "sourceRoots" -> " src/main/scala , ,/work/shared/../agent/src ,"
      )

      load(options = options) shouldBe Right(
        defaults.copy(
          dataRoot = workingDirectory.resolve("replay-data"),
          reportRoot = Paths.get("/work/agent/build/reports/replay"),
          sourceRoots = Vector(workingDirectory.resolve("src/main/scala"), Paths.get("/work/agent/src"))
        )
      )
    }

    "choose between 1 and 8 workers when none are configured" in {
      val workers = ReplaySettings
        .load(options = ReplayOptions(Map("workers" -> "0")), adapterSettings = ConfigFactory.empty())
        .map(_.workers)

      workers.map(count => count >= 1 && count <= 8) shouldBe Right(true)
    }

    "delete a pack after its replay when nothing is retained" in {
      load(options = Map("retain" -> "none")) shouldBe Right(defaults.copy(retainPacks = false))
    }

    "draw a bar for every hour in flight when the progress style is bars" in {
      load(options = Map("progressStyle" -> "bars")) shouldBe
        Right(defaults.copy(progress = defaults.progress.copy(bars = true)))
      load(options = Map("progressStyle" -> "lines")) shouldBe Right(defaults)
    }

    "refuse a progress style it does not know" in {
      load(options = Map("progressStyle" -> "spinner")) shouldBe Left(
        ReplayError.Setup("bad settings: requirement failed: replay.progress.style must be one of lines, bars")
      )
    }

    "refuse a retain mode it does not know" in {
      load(options = Map("retain" -> "forever")) shouldBe Left(
        ReplayError.Setup("bad settings: requirement failed: replay.store.retain must be one of window, none")
      )
    }

    "refuse limits that are too small or too large, and name every one of them" in {
      val options = Map("warehouseQueries" -> "0", "batchSize" -> "0", "jvm.heapMb" -> "2048", "runTimeLimitMs" -> "0")

      load(options = options) shouldBe Left(
        ReplayError.Setup(
          "replay.warehouse.maxConcurrentQueries must be at least 1; replay.sync.batchSize must be at least 1; " +
            "replay.jvm.heapMb must be between 128 and 1024 (N3); replay.runTimeLimitMs must be at least 1"
        )
      )
    }

    "refuse the other limits that cannot work, and name every one of them" in {
      val options = Map(
        "storeMaxGb" -> "0",
        "store.gzipLevel" -> "10",
        "warehouse.queryTimeoutSeconds" -> "0",
        "resources.intervalMs" -> "0",
        "cleanup.packDays" -> "0",
        "report.maxRunIdsPerGroup" -> "0"
      )

      load(options = options) shouldBe Left(
        ReplayError.Setup(
          "replay.store.maxGb must be at least 1; replay.store.gzipLevel must be between 0 and 9; " +
            "replay.warehouse.queryTimeoutSeconds must be at least 1; " +
            "replay.resources.intervalMs and replay.resources.workerHeapIntervalMs must be at least 1; " +
            "replay.cleanup.sessionDays and replay.cleanup.packDays must be at least 1; " +
            "replay.report.maxRunIdsPerGroup and replay.compare.maxDifferencesPerRun must be at least 1"
        )
      )
    }

    "read the progress options by their short names, and the hour that the stand-in holds by its path" in {
      val options = Map(
        "progressSeconds" -> "10",
        "stalledAfterSeconds" -> "45",
        "mock.sourceModel.stallHour" -> "2026112716",
        "mock.sourceModel.stallAfterRuns" -> "4000",
        "mock.sourceModel.stallSeconds" -> "180"
      )

      load(options = options) shouldBe Right(
        defaults.copy(
          progress = defaults.progress.copy(intervalSeconds = 10, stalledAfterSeconds = 45),
          mock = defaults.mock.copy(sourceModel =
            defaults.mock.sourceModel.copy(stallHour = "2026112716", stallAfterRuns = 4000, stallSeconds = 180)
          )
        )
      )
    }

    "read the progress files as often as the lines come, and every 30 seconds when the lines are turned off" in {
      val everyTenSeconds = load(options = Map("progressSeconds" -> "10"))
      val linesOff = load(options = Map("progressSeconds" -> "0"))

      everyTenSeconds.map(_.progress.readIntervalSeconds) shouldBe Right(10)
      linesOff.map(settings => settings.progress.intervalSeconds -> settings.progress.readIntervalSeconds) shouldBe
        Right(0 -> 30)
    }

    "refuse progress limits that cannot work, and name every one of them" in {
      val options = Map(
        "progressSeconds" -> "-1",
        "stalledAfterSeconds" -> "0",
        "progress.slowBelow" -> "1.5"
      )

      load(options = options) shouldBe Left(
        ReplayError.Setup(
          "replay.progress.intervalSeconds must be at least 0; " +
            "replay.progress.workerIntervalMs and replay.progress.stalledAfterSeconds must be at least 1; " +
            "replay.progress.slowBelow must be between 0 and 1"
        )
      )
    }

    "accept the smallest limits" in {
      val options = Map("warehouseQueries" -> "1", "batchSize" -> "1", "jvm.heapMb" -> "128", "runTimeLimitMs" -> "1")

      load(options = options) shouldBe Right(
        defaults.copy(maxConcurrentQueries = 1, batchSize = 1, heapMb = 128, runTimeLimitMs = 1L)
      )
    }

    "refuse a worker heap just outside 128 to 1024 MB" in {
      val refused = Left(ReplayError.Setup("replay.jvm.heapMb must be between 128 and 1024 (N3)"))

      load(options = Map("jvm.heapMb" -> "127")) shouldBe refused
      load(options = Map("jvm.heapMb" -> "1025")) shouldBe refused
    }

    "refuse a time zone that does not exist" in {
      val adapterSettings = ConfigFactory.parseString("""replay.productionZone = "Mars/Olympus"""")

      load(options = Map.empty, adapterSettings = adapterSettings) shouldBe Left(
        ReplayError.Setup("bad settings: Unknown time-zone ID: Mars/Olympus")
      )
    }

    "refuse a number that is not a number" in {
      load(options = Map("batchSize" -> "many")) shouldBe Left(
        ReplayError.Setup("bad settings: hardcoded value: sync.batchSize has type STRING rather than NUMBER")
      )
    }
  }
}

package replay.config

import com.typesafe.config.Config
import com.typesafe.config.ConfigFactory
import java.nio.file.Path
import java.nio.file.Paths
import java.time.ZoneId
import replay.model.ReplayError
import scala.jdk.CollectionConverters._
import scala.util.Try

// The cost model of the stand-in warehouse (docs/0-requirements.md, section 3.3).
final case class SourceModelSettings(
    fixedMs: Double,
    perRunMs: Double,
    countMs: Double,
    contention: Vector[Double],
    drift: Double,
    timeScale: Double,
    maxConcurrentQueries: Int,
    stallHour: String,
    stallAfterRuns: Int,
    stallSeconds: Int
)

final case class MockSettings(
    seed: Long,
    runsPerHour: Int,
    payloadKb: Int,
    sourceModel: SourceModelSettings
)

// R16: how often progress is written and printed, and when an hour counts as slow or stalled.
final case class ProgressSettings(
    intervalSeconds: Int,
    workerIntervalMs: Long,
    stalledAfterSeconds: Int,
    slowBelow: Double,
    bars: Boolean
) {
  // With the progress lines turned off (0), the files are still read, to find a stalled hour.
  def readIntervalSeconds: Int = if (intervalSeconds > 0) intervalSeconds else ProgressSettings.ReadSecondsWithoutLines
}

object ProgressSettings {
  private val ReadSecondsWithoutLines = 30
}

final case class WarehouseSettings(
    url: String,
    taskTable: String,
    callTable: String,
    streamRows: Boolean,
    queryTimeoutSeconds: Int
)

// Every limit of the framework is one field here, and one key in reference.conf.
final case class ReplaySettings(
    productionZone: ZoneId,
    dataRoot: Path,
    reportRoot: Path,
    maxConcurrentQueries: Int,
    batchSize: Int,
    workers: Int,
    heapMb: Int,
    runTimeLimitMs: Long,
    storeMaxGb: Long,
    retainPacks: Boolean,
    gzipLevel: Int,
    sourceKind: String,
    maskTokens: Set[String],
    maxDifferencesPerRun: Int,
    boundarySuffixes: Vector[String],
    maxRunIdsPerGroup: Int,
    maxCoverageGaps: Int,
    coverageEnabled: Boolean,
    sourceRoots: Vector[Path],
    resourceIntervalMs: Long,
    workerHeapIntervalMs: Long,
    cleanupSessionDays: Long,
    cleanupPackDays: Long,
    progress: ProgressSettings,
    warehouse: WarehouseSettings,
    mock: MockSettings
)

object ReplaySettings {
  private val MaxAutoWorkers = 8
  private val RetainModes = Set("window", "none")
  private val ProgressStyles = Set("lines", "bars")

  def load(options: ReplayOptions, adapterSettings: Config): Either[ReplayError, ReplaySettings] =
    Try {
      val merged = ConfigFactory
        .parseMap(options.settingOverrides.asJava)
        .withFallback(adapterSettings)
        .withFallback(ConfigFactory.defaultReference())
        .resolve()
      read(merged.getConfig("replay"))
    }.toEither.left
      .map(error => ReplayError.Setup(s"bad settings: ${error.getMessage}"))
      .flatMap(validate)

  private def read(config: Config): ReplaySettings = {
    val model = config.getConfig("mock.sourceModel")
    ReplaySettings(
      productionZone = ZoneId.of(config.getString("productionZone")),
      dataRoot = folder(config.getString("dataRoot")),
      reportRoot = folder(config.getString("report.root")),
      maxConcurrentQueries = config.getInt("warehouse.maxConcurrentQueries"),
      batchSize = config.getInt("sync.batchSize"),
      workers = autoWorkers(config.getInt("workers")),
      heapMb = config.getInt("jvm.heapMb"),
      runTimeLimitMs = config.getLong("runTimeLimitMs"),
      storeMaxGb = config.getLong("store.maxGb"),
      retainPacks = retainMode(config) == "window",
      gzipLevel = config.getInt("store.gzipLevel"),
      sourceKind = config.getString("source.kind"),
      maskTokens = config.getStringList("compare.maskTokens").asScala.toSet,
      maxDifferencesPerRun = config.getInt("compare.maxDifferencesPerRun"),
      boundarySuffixes = config.getStringList("wiring.boundarySuffixes").asScala.toVector,
      maxRunIdsPerGroup = config.getInt("report.maxRunIdsPerGroup"),
      maxCoverageGaps = config.getInt("report.maxCoverageGaps"),
      coverageEnabled = config.getBoolean("coverage.enabled"),
      sourceRoots =
        config.getString("coverage.sourceRoots").split(',').toVector.map(_.trim).filter(_.nonEmpty).map(folder),
      resourceIntervalMs = config.getLong("resources.intervalMs"),
      workerHeapIntervalMs = config.getLong("resources.workerHeapIntervalMs"),
      cleanupSessionDays = config.getLong("cleanup.sessionDays"),
      cleanupPackDays = config.getLong("cleanup.packDays"),
      progress = ProgressSettings(
        intervalSeconds = config.getInt("progress.intervalSeconds"),
        workerIntervalMs = config.getLong("progress.workerIntervalMs"),
        stalledAfterSeconds = config.getInt("progress.stalledAfterSeconds"),
        slowBelow = config.getDouble("progress.slowBelow"),
        bars = progressStyle(config) == "bars"
      ),
      warehouse = WarehouseSettings(
        url = config.getString("warehouse.url"),
        taskTable = config.getString("warehouse.taskTable"),
        callTable = config.getString("warehouse.callTable"),
        streamRows = config.getBoolean("warehouse.streamRows"),
        queryTimeoutSeconds = config.getInt("warehouse.queryTimeoutSeconds")
      ),
      mock = MockSettings(
        seed = config.getLong("mock.seed"),
        runsPerHour = config.getInt("mock.runsPerHour"),
        payloadKb = config.getInt("mock.payloadKb"),
        sourceModel = SourceModelSettings(
          fixedMs = model.getDouble("fixedMs"),
          perRunMs = model.getDouble("perRunMs"),
          countMs = model.getDouble("countMs"),
          contention = model.getDoubleList("contention").asScala.map(_.doubleValue).toVector,
          drift = model.getDouble("drift"),
          timeScale = model.getDouble("timeScale"),
          maxConcurrentQueries = model.getInt("maxConcurrentQueries"),
          stallHour = model.getString("stallHour"),
          stallAfterRuns = model.getInt("stallAfterRuns"),
          stallSeconds = model.getInt("stallSeconds")
        )
      )
    )
  }

  private def folder(path: String): Path = Paths.get(path).toAbsolutePath.normalize

  private def retainMode(config: Config): String = {
    val mode = config.getString("store.retain")
    require(RetainModes.contains(mode), s"replay.store.retain must be one of ${RetainModes.mkString(", ")}")
    mode
  }

  private def progressStyle(config: Config): String = {
    val style = config.getString("progress.style")
    require(ProgressStyles.contains(style), s"replay.progress.style must be one of ${ProgressStyles.mkString(", ")}")
    style
  }

  private def autoWorkers(configured: Int): Int =
    if (configured > 0) configured
    else math.max(1, math.min(Runtime.getRuntime.availableProcessors - 2, MaxAutoWorkers))

  private def validate(settings: ReplaySettings): Either[ReplayError, ReplaySettings] = {
    val problems = Vector(
      Some("replay.warehouse.maxConcurrentQueries must be at least 1").filter(_ => settings.maxConcurrentQueries < 1),
      Some("replay.sync.batchSize must be at least 1").filter(_ => settings.batchSize < 1),
      Some("replay.jvm.heapMb must be between 128 and 1024 (N3)").filter(_ =>
        settings.heapMb < 128 || settings.heapMb > 1024
      ),
      Some("replay.runTimeLimitMs must be at least 1").filter(_ => settings.runTimeLimitMs < 1),
      Some("replay.store.maxGb must be at least 1").filter(_ => settings.storeMaxGb < 1),
      Some("replay.store.gzipLevel must be between 0 and 9").filter(_ =>
        settings.gzipLevel < 0 || settings.gzipLevel > 9
      ),
      Some("replay.warehouse.queryTimeoutSeconds must be at least 1").filter(_ =>
        settings.warehouse.queryTimeoutSeconds < 1
      ),
      Some("replay.resources.intervalMs and replay.resources.workerHeapIntervalMs must be at least 1").filter(_ =>
        settings.resourceIntervalMs < 1 || settings.workerHeapIntervalMs < 1
      ),
      Some("replay.cleanup.sessionDays and replay.cleanup.packDays must be at least 1").filter(_ =>
        settings.cleanupSessionDays < 1 || settings.cleanupPackDays < 1
      ),
      Some("replay.report.maxRunIdsPerGroup and replay.compare.maxDifferencesPerRun must be at least 1").filter(_ =>
        settings.maxRunIdsPerGroup < 1 || settings.maxDifferencesPerRun < 1
      ),
      Some("replay.progress.intervalSeconds must be at least 0").filter(_ => settings.progress.intervalSeconds < 0),
      Some("replay.progress.workerIntervalMs and replay.progress.stalledAfterSeconds must be at least 1").filter(_ =>
        settings.progress.workerIntervalMs < 1 || settings.progress.stalledAfterSeconds < 1
      ),
      Some("replay.progress.slowBelow must be between 0 and 1").filter(_ =>
        settings.progress.slowBelow < 0 || settings.progress.slowBelow > 1
      )
    ).flatten
    if (problems.isEmpty) Right(settings) else Left(ReplayError.Setup(problems.mkString("; ")))
  }
}

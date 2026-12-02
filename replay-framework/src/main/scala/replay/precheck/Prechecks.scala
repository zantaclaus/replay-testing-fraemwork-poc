package replay.precheck

import cats.data.EitherT
import com.google.inject.Inject
import com.google.inject.Singleton
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import replay.compare.DifferenceRenderer
import replay.compare.RuleEngine
import replay.config.ReplaySettings
import replay.coverage.CoverageAgent
import replay.logging.Logging
import replay.model.HourId
import replay.model.ReplayError
import replay.progress.ProgressLines
import replay.replayer.ProductionWiring
import replay.repository.WarehouseConnector
import replay.source.RunSource
import replay.store.DataLayout
import replay.store.Janitor
import replay.store.PackReader
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.jdk.CollectionConverters._
import scala.util.Using

final case class WindowPlan(
    runsToSync: Map[HourId, Long],
    estimatedGrowthBytes: Long,
    freeBytes: Long,
    storeBytes: Long,
    bytesToEvict: Long
)

// Everything that can be refused before a single row is pulled (R14, N5, S1, S4, R4, R5).
@Singleton
class Prechecks @Inject() (
    replaySettings: ReplaySettings,
    dataLayout: DataLayout,
    ruleEngine: RuleEngine,
    differenceRenderer: DifferenceRenderer,
    productionWiring: ProductionWiring,
    runSource: RunSource,
    packReader: PackReader,
    warehouseConnector: WarehouseConnector,
    coverageAgent: CoverageAgent,
    janitor: Janitor,
    gitWorkTrees: GitWorkTrees,
    progressLines: ProgressLines
)(implicit executionContext: ExecutionContext)
    extends Logging {

  // Until real packs exist to measure: one recorded run is about 270 KB raw, and JSON compresses about 5x.
  private val AssumedPackBytesPerRun = 54L * 1024
  private val Headroom = 1.2
  private val BytesPerGb = 1024L * 1024 * 1024

  // What every command needs. Commands that do not run the code under test need nothing more.
  def storeEnvironment(): Either[ReplayError, Unit] =
    for {
      _ <- timeZone()
      _ <- dataRootOutsideGit()
      _ <- reportRootIgnoredByGit()
      _ <- noHeapDumps()
      _ <- warehouseLogin()
    } yield ()

  def environment(): Either[ReplayError, Unit] =
    for {
      _ <- storeEnvironment()
      _ <- ruleEngine.validate
      _ <- differenceRenderer.validate
      _ <- productionWiring.build()
      _ <- coverageAgent.check()
    } yield ()

  // S3: with the real warehouse, a missing login or a login in the URL is refused before anything else happens.
  private def warehouseLogin(): Either[ReplayError, Unit] =
    if (replaySettings.sourceKind == Prechecks.Jdbc) warehouseConnector.check() else Right(())

  // N5: results depend on the zone the code runs in, so another zone is refused, never silently corrected.
  def timeZone(): Either[ReplayError, Unit] = {
    val actual = ZoneId.systemDefault()
    if (actual.getRules == replaySettings.productionZone.getRules) Right(())
    else
      Left(
        ReplayError.Setup(
          s"this JVM runs in zone ${actual.getId}, the production zone is ${replaySettings.productionZone.getId}. " +
            s"Start it with -Duser.timezone=${replaySettings.productionZone.getId} (the Gradle tasks do this)"
        )
      )
  }

  // S1: recorded data must never end up in a repository.
  private def dataRootOutsideGit(): Either[ReplayError, Unit] =
    gitWorkTrees.enclosing(replaySettings.dataRoot) match {
      case Some(workTree) =>
        Left(ReplayError.Setup(
          s"the data root ${replaySettings.dataRoot} is inside the git work tree $workTree. Choose a folder outside any repository"
        ))
      case None => Right(())
    }

  // S1: reports are written next to the code. A report holds no raw payload (S2), but it names recorded runs,
  // so it must never be committed: inside a work tree, git has to ignore the report folder.
  private def reportRootIgnoredByGit(): Either[ReplayError, Unit] = {
    val reportRoot = replaySettings.reportRoot
    gitWorkTrees.enclosing(reportRoot) match {
      case Some(workTree) =>
        gitWorkTrees.ignores(workTree = workTree, folder = reportRoot) match {
          case Right(true) => Right(())
          case Right(false) =>
            Left(ReplayError.Setup(
              s"the report folder $reportRoot is inside the git work tree $workTree and git does not ignore it. " +
                "Add it to .gitignore, or choose another folder with -Preplay.reportRoot=..."
            ))
          case Left(problem) =>
            Left(ReplayError.Setup(s"cannot check that git ignores the report folder $reportRoot: $problem"))
        }
      case None => Right(())
    }
  }

  // S4: memory evidence comes from metrics only.
  private def noHeapDumps(): Either[ReplayError, Unit] =
    if (ManagementFactory.getRuntimeMXBean.getInputArguments.asScala.exists(_.contains("+HeapDumpOnOutOfMemoryError")))
      Left(ReplayError.Setup("heap dumps are not allowed: remove -XX:+HeapDumpOnOutOfMemoryError"))
    else Right(())

  // R14: every hour that must be pulled has data, and the disk can hold what the session will add.
  def window(toSync: Vector[HourId], keep: Set[HourId]): EitherT[Future, ReplayError, WindowPlan] =
    countRuns(toSync).subflatMap { counts =>
      val empty = counts.collect { case (hour, runs) if runs == 0 => hour.key }.toVector.sorted
      val growth = counts.values.sum * packBytesPerRun
      val inFlight = (replaySettings.maxConcurrentQueries + replaySettings.workers) *
        counts.values.maxOption.getOrElse(0L) * packBytesPerRun
      val needed = ((if (replaySettings.retainPacks) growth else inFlight) * Headroom).toLong
      val cap = replaySettings.storeMaxGb * BytesPerGb
      for {
        _ <- Either.cond(
          empty.isEmpty,
          (),
          ReplayError.Precheck(s"${empty.size} hours have no data in the warehouse: ${empty.take(12).mkString(", ")}")
        )
        // N4: the store never outgrows its cap. Packs of hours outside this window can make room.
        // Nothing is deleted here: the command evicts them when it really starts.
        overCap = if (replaySettings.retainPacks) math.max(0L, janitor.storeBytes + growth - cap) else 0L
        plan = WindowPlan(
          runsToSync = counts,
          estimatedGrowthBytes = growth,
          freeBytes = freeBytes,
          storeBytes = janitor.storeBytes,
          bytesToEvict = overCap
        )
        _ <- Either.cond(
          needed <= plan.freeBytes,
          (),
          ReplayError.Precheck(
            s"not enough disk: about ${gb(needed)} GB needed, ${gb(plan.freeBytes)} GB free under ${replaySettings.dataRoot}"
          )
        )
        _ <- Either.cond(
          overCap <= janitor.evictableBytes(keep),
          (),
          ReplayError.Precheck(
            s"the store would grow to about ${gb(plan.storeBytes + growth)} GB, the cap is ${replaySettings.storeMaxGb} GB " +
              "(replay.store.maxGb), and the packs outside this window cannot make enough room. " +
              "Use fewer days, a larger cap, or -Preplay.retain=none"
          )
        )
      } yield plan
    }

  // Counting is warehouse work too, so it never runs more queries at once than the cap (N2).
  private def countRuns(hours: Vector[HourId]): EitherT[Future, ReplayError, Map[HourId, Long]] = {
    val lastLineAt = new AtomicLong(System.currentTimeMillis())
    hours.grouped(replaySettings.maxConcurrentQueries).foldLeft(
      EitherT.rightT[Future, ReplayError](Map.empty[HourId, Long])
    ) {
      (counted, group) =>
        counted.flatMap { known =>
          EitherT(Future.traverse(group)(hour => runSource.countRuns(hour).map(runs => hour -> runs).value).map {
            results =>
              results.collectFirst { case Left(error) => error }.toLeft {
                val counts = known ++ results.collect { case Right(pair) => pair }
                reportCounting(counts = counts, hours = hours.size, lastLineAt = lastLineAt)
                counts
              }
          })
        }
    }
  }

  // R16: a long window takes minutes to count, so the count reports like the pull does. The last group gets no
  // line: the result of the pre-checks follows at once.
  private def reportCounting(counts: Map[HourId, Long], hours: Int, lastLineAt: AtomicLong): Unit = {
    val intervalMs = replaySettings.progress.intervalSeconds * 1000L
    val now = System.currentTimeMillis()
    if (intervalMs > 0 && counts.size < hours && now - lastLineAt.get >= intervalMs) {
      lastLineAt.set(now)
      log.info(progressLines.counting(hoursCounted = counts.size, hoursTotal = hours, runs = counts.values.sum))
    }
  }

  // Packs that already exist tell the real size of a run. Without any, an assumption is used.
  private def packBytesPerRun: Long = {
    val manifests = packDirectories.flatMap(pack => packReader.manifest(pack).toOption).filter(_.runs > 0)
    if (manifests.isEmpty) AssumedPackBytesPerRun else manifests.map(_.packBytes).sum / manifests.map(_.runs).sum
  }

  private def packDirectories: Vector[Path] =
    Using(Files.walk(dataLayout.storeRoot)) { walk =>
      walk.iterator().asScala.filter(_.getFileName.toString == DataLayout.ManifestFile).map(_.getParent).toVector
    }.getOrElse(Vector.empty)

  private def freeBytes: Long = {
    // The data root and the folders above it, nearest first. The root of the file system has no parent.
    val upwards = Iterator.unfold(Option(replaySettings.dataRoot))(_.map(folder => folder -> Option(folder.getParent)))
    val existing = upwards.find(Files.exists(_))
    existing.fold(0L)(directory => Files.getFileStore(directory).getUsableSpace)
  }

  private def gb(bytes: Long): String = "%.1f".formatLocal(Locale.ROOT, bytes.toDouble / BytesPerGb)
}

object Prechecks {
  private val Jdbc = "jdbc"
}

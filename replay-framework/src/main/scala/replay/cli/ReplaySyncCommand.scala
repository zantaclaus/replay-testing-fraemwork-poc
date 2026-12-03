package replay.cli

import cats.data.EitherT
import com.google.inject.Inject
import replay.adapter.ReplayAdapter
import replay.config.ReplayOptions
import replay.config.ReplaySettings
import replay.logging.Logging
import replay.logging.SessionLog
import replay.model.HourId
import replay.model.ReplayError
import replay.precheck.Prechecks
import replay.session.Scheduler
import replay.session.SessionStore
import replay.session.WorkerLauncher
import replay.store.DataLayout
import replay.store.Janitor
import replay.store.PackReader
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

// Only the sync half: fill the local store for a window, for example overnight. Nothing is replayed.
class ReplaySyncCommand @Inject() (
    replayOptions: ReplayOptions,
    replaySettings: ReplaySettings,
    replayAdapter: ReplayAdapter,
    dataLayout: DataLayout,
    prechecks: Prechecks,
    packReader: PackReader,
    sessionStore: SessionStore,
    scheduler: Scheduler,
    workerLauncher: WorkerLauncher,
    windowOptions: WindowOptions,
    janitor: Janitor,
    sessionLog: SessionLog
)(implicit executionContext: ExecutionContext)
    extends Command
    with Logging {

  private val BytesPerGb = 1024.0 * 1024 * 1024

  override def run(): EitherT[Future, ReplayError, Unit] = {
    // R16: every line of the command is kept, and goes into the file of the session once it has a folder.
    sessionLog.keep()
    val ran = for {
      _ <- EitherT.fromEither[Future](prechecks.storeEnvironment())
      _ = if (replayOptions.flag("dryRun")) () else janitor.sweep()
      hours <- EitherT.fromEither[Future](windowOptions.hours())
      toSync = hours.filterNot(hour => packReader.exists(dataLayout.packDirectory(hour)))
      plan <- prechecks.window(toSync = toSync, keep = hours.toSet)
      _ = log.info(
        f"sync        agent ${replayAdapter.name} · ${hours.head.key} to ${hours.last.next.key} · " +
          f"${hours.size - toSync.size}%d hours already local · ${toSync.size}%d hours to pull " +
          f"(${plan.runsToSync.values.sum}%,d runs, about ${plan.estimatedGrowthBytes / BytesPerGb}%.1f GB) · " +
          f"${replaySettings.maxConcurrentQueries}%d queries · batch ${replaySettings.batchSize}%,d"
      )
      _ <-
        if (replayOptions.flag("dryRun"))
          EitherT.rightT[Future, ReplayError](log.info("dry run     nothing was pulled"))
        else {
          janitor.makeRoom(bytes = plan.bytesToEvict, keep = hours.toSet)
          EitherT(Future(pull(hours = hours, toSync = toSync, expectedRuns = plan.runsToSync)))
        }
    } yield ()
    EitherT(ran.value.andThen { case _ => sessionLog.close() })
  }

  private def pull(
      hours: Vector[HourId],
      toSync: Vector[HourId],
      expectedRuns: Map[HourId, Long]
  ): Either[ReplayError, Unit] = {
    val session = SessionStore.SyncPrefix + sessionStore.newId()
    val started = System.currentTimeMillis()
    janitor.claimStaging(session)
    // A sync that finds every hour in the store starts no worker, and leaves no folder behind.
    if (toSync.nonEmpty) sessionLog.writeTo(session)
    // R15: an interrupt stops the workers and removes whatever was half built.
    Runtime.getRuntime.addShutdownHook(new Thread(() => {
      workerLauncher.stopAll()
      janitor.releaseStaging(session)
    }))
    val synced = scheduler.syncOnly(
      session = session,
      window = hours,
      hours = toSync,
      expectedRuns = expectedRuns,
      replayOptions = replayOptions
    )
    janitor.releaseStaging(session)

    val manifests = synced.collect { case (_, Right(manifest)) => manifest }
    val failed = synced.collect { case (hour, Left(reason)) => s"${hour.key} ($reason)" }
    val seconds = math.max(0.001, (System.currentTimeMillis() - started) / 1000.0)
    val runs = manifests.map(_.runs).sum
    val rawBytes = manifests.map(_.rawBytes).sum
    val packBytes = manifests.map(_.packBytes).sum
    log.info(
      f"synced      ${manifests.size}%d hours · $runs%,d runs in $seconds%.1f s (${runs / seconds}%.0f runs/s) · " +
        f"${rawBytes / BytesPerGb}%.2f GB of rows into ${packBytes / BytesPerGb}%.2f GB of packs " +
        f"(${if (packBytes > 0) rawBytes.toDouble / packBytes else 0.0}%.1fx) · store ${janitor.storeBytes / BytesPerGb}%.2f GB"
    )
    if (failed.isEmpty) Right(())
    else Left(ReplayError.Io(s"${failed.size} hours could not be pulled: ${failed.mkString("; ")}"))
  }
}

package replay.session

import com.google.inject.Inject
import com.google.inject.Singleton
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import replay.config.ReplayOptions
import replay.config.ReplaySettings
import replay.logging.Logging
import replay.model.HourId
import replay.model.UnitSummary
import replay.model.Verdict
import replay.report.HourOutcome
import replay.store.DataLayout
import replay.store.Janitor
import replay.store.PackManifest
import replay.store.PackReader
import replay.store.PackWriter
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.concurrent.duration.Duration

// Runs the hours of a session through two queues with separate limits:
// sync (at most maxConcurrentQueries, N2) and replay (at most `workers`). An hour is replayed as soon as its pack is ready.
@Singleton
class Scheduler @Inject() (
    replaySettings: ReplaySettings,
    dataLayout: DataLayout,
    workerLauncher: WorkerLauncher,
    packReader: PackReader,
    janitor: Janitor,
    resultsReader: ResultsReader
) extends Logging {

  // Only the sync half: every hour that is not in the store yet is pulled, at most maxConcurrentQueries at once.
  def syncOnly(
      session: String,
      hours: Vector[HourId],
      replayOptions: ReplayOptions
  ): Vector[(HourId, Either[String, PackManifest])] = {
    val syncPool = Executors.newFixedThreadPool(replaySettings.maxConcurrentQueries)
    val syncQueue = ExecutionContext.fromExecutor(syncPool)
    val pending = hours.map { hour =>
      sync(hour = hour, session = session, replayOptions = replayOptions)(syncQueue).map { synced =>
        val result = synced.flatMap { _ =>
          packReader.manifest(dataLayout.packDirectory(hour)).left.map(_.message)
        }
        log.info(
          result.fold(
            reason => s"hour ${hour.key} FAILED: $reason",
            manifest =>
              f"hour ${hour.key} in the store · ${manifest.runs}%,d runs · ${manifest.packBytes / 1048576.0}%.0f MB (${manifest.compressionRatio}%.1fx)"
          )
        )
        hour -> result
      }(syncQueue)
    }
    val synced = Await.result(collect(pending)(syncQueue), Duration.Inf)
    syncPool.shutdown()
    synced
  }

  def run(
      session: String,
      hours: Vector[HourId],
      expectedRuns: Map[HourId, Long],
      replayOptions: ReplayOptions
  ): Vector[HourOutcome] = {
    val syncPool = Executors.newFixedThreadPool(replaySettings.maxConcurrentQueries)
    val replayPool = Executors.newFixedThreadPool(replaySettings.workers)
    val syncQueue = ExecutionContext.fromExecutor(syncPool)
    val replayQueue = ExecutionContext.fromExecutor(replayPool)
    val progress = new Scheduler.Progress(total = hours.size)

    val pending = hours.map { hour =>
      val fromStore = packReader.exists(dataLayout.packDirectory(hour))
      sync(hour = hour, session = session, replayOptions = replayOptions)(syncQueue)
        .map {
          case Right(_) =>
            replay(hour = hour, session = session, expectedRuns = expectedRuns, replayOptions = replayOptions).copy(
              fromStore = fromStore
            )
          case Left(reason) => failed(hour = hour, reason = reason, expectedRuns = expectedRuns)
        }(replayQueue)
        .map { outcome =>
          log.info(progress.line(outcome))
          outcome
        }(replayQueue)
    }
    val outcomes = Await.result(collect(pending)(replayQueue), Duration.Inf)
    syncPool.shutdown()
    replayPool.shutdown()
    outcomes
  }

  private def collect[A](pending: Vector[Future[A]])(implicit queue: ExecutionContext): Future[Vector[A]] =
    Future.sequence(pending)

  private def sync(
      hour: HourId,
      session: String,
      replayOptions: ReplayOptions
  )(queue: ExecutionContext): Future[Either[String, Unit]] =
    if (packReader.exists(dataLayout.packDirectory(hour))) Future.successful(Right(()))
    else Future(workerLauncher.run(
      step = Scheduler.SyncStep,
      hour = hour,
      session = session,
      replayOptions = replayOptions
    ))(queue)

  private def replay(
      hour: HourId,
      session: String,
      expectedRuns: Map[HourId, Long],
      replayOptions: ReplayOptions
  ): HourOutcome = {
    val pack = dataLayout.packDirectory(hour)
    val manifest = packReader.manifest(pack).toOption
    janitor.markUsed(pack)
    // A resumed session finds the summaries of finished hours and does not replay them again (R11).
    val finished = resultsReader.summary(session = session, hour = hour).filter(_.done)
    val summary = finished.getOrElse {
      workerLauncher
        .run(step = Scheduler.ReplayStep, hour = hour, session = session, replayOptions = replayOptions)
        .flatMap(_ =>
          resultsReader.summary(session = session, hour = hour).toRight("the replay worker wrote no summary")
        )
        .fold(
          reason =>
            UnitSummary.failed(
              hour = hour,
              reason = reason,
              expectedRuns = manifest.fold(expectedRuns.getOrElse(hour, 0L))(_.runs)
            ),
          identity
        )
    }
    // R15: without a store, the pack is deleted as soon as its replay ended, whatever the outcome.
    if (replaySettings.retainPacks) () else PackWriter.deleteTree(pack)
    HourOutcome(hour = hour, summary = summary, manifest = manifest, fromStore = false)
  }

  private def failed(hour: HourId, reason: String, expectedRuns: Map[HourId, Long]): HourOutcome =
    HourOutcome(
      hour = hour,
      summary = UnitSummary.failed(hour = hour, reason = reason, expectedRuns = expectedRuns.getOrElse(hour, 0L)),
      manifest = None,
      fromStore = false
    )
}

object Scheduler {
  val SyncStep = "sync"
  val ReplayStep = "replay"

  private final class Progress(total: Int) {
    private val done = new AtomicInteger(0)
    private val runs = new AtomicLong(0)
    private val counts = Verdict.all.map(verdict => verdict -> new AtomicLong(0)).toMap

    def line(outcome: HourOutcome): String = {
      runs.addAndGet(outcome.summary.runs)
      Verdict.all.foreach(verdict => counts(verdict).addAndGet(outcome.summary.verdicts.getOrElse(verdict.name, 0L)))
      val shares = Verdict.all.map { verdict =>
        f"${verdict.title.toLowerCase} ${counts(verdict).get * 100.0 / math.max(1L, runs.get)}%.2f%%"
      }
      val state = outcome.summary.failure.fold("")(reason => s" · FAILED: $reason")
      f"hour ${outcome.hour.key} done (${done.incrementAndGet()}%d/$total%d) · ${runs.get}%,d runs · ${shares.mkString(" · ")}$state"
    }
  }
}

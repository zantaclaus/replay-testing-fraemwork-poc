package replay.session

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.syntax.EncoderOps
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import replay.config.ReplayOptions
import replay.config.ReplaySettings
import replay.logging.Logging
import replay.model.HourId
import replay.model.UnitSummary
import replay.model.Verdict
import replay.progress.Stage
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
import scala.util.Try

// Runs the hours of a session through two queues with separate limits:
// sync (at most maxConcurrentQueries, N2) and replay (at most `workers`). An hour is replayed as soon as its pack is ready.
@Singleton
class Scheduler @Inject() (
    replaySettings: ReplaySettings,
    dataLayout: DataLayout,
    workerLauncher: WorkerLauncher,
    packReader: PackReader,
    janitor: Janitor,
    resultsReader: ResultsReader,
    progressReporter: ProgressReporter
) extends Logging {

  // Only the sync half: every hour that is not in the store yet is pulled, at most maxConcurrentQueries at once.
  // The window has every hour of the command, also those in the store: the panel shows them all.
  def syncOnly(
      session: String,
      window: Vector[HourId],
      hours: Vector[HourId],
      expectedRuns: Map[HourId, Long],
      replayOptions: ReplayOptions
  ): Vector[(HourId, Either[String, PackManifest])] = {
    val syncPool = Executors.newFixedThreadPool(replaySettings.maxConcurrentQueries)
    val syncQueue = ExecutionContext.fromExecutor(syncPool)
    progressReporter.start(
      session = session,
      window = window,
      toPull = runsToPull(hours = hours, expectedRuns = expectedRuns),
      toReplay = Map.empty
    )
    val pending = hours.map { hour =>
      pull(hour = hour, session = session, replayOptions = replayOptions)(syncQueue).map { pulled =>
        val result = pulled.flatMap(_ => packReader.manifest(dataLayout.packDirectory(hour)).left.map(_.message))
        result.left.foreach(reason => progressReporter.line(failed(hour = hour, reason = reason)))
        hour -> result
      }(syncQueue)
    }
    try Await.result(collect(pending)(syncQueue), Duration.Inf)
    finally {
      progressReporter.stop()
      syncPool.shutdown()
    }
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
    // A resumed session finds the summaries of finished hours and does not replay them again (R11).
    val finished = hours.flatMap { hour =>
      resultsReader.summary(session = session, hour = hour).filter(_.done).map(summary => hour -> summary)
    }.toMap
    progressReporter.start(
      session = session,
      window = hours,
      toPull = runsToPull(hours = hours, expectedRuns = expectedRuns),
      toReplay = hours.map { hour =>
        hour -> finished.get(hour).fold(runsToReplay(hour = hour, session = session, expectedRuns = expectedRuns))(
          _.runs
        )
      }.toMap
    )
    finished.foreach { case (hour, summary) =>
      progressReporter.replayed(hour = hour, runs = summary.runs, replayMs = 0L)
    }

    val pending = hours.map { hour =>
      // The line of an hour is printed where the hour ends, and not as one more task that waits for a free worker.
      pull(hour = hour, session = session, replayOptions = replayOptions)(syncQueue).flatMap {
        case Right(_) =>
          Future {
            val outcome = replay(
              hour = hour,
              session = session,
              expectedRuns = expectedRuns,
              finished = finished.get(hour),
              replayOptions = replayOptions
            )
            finish(outcome = outcome, progress = progress)
          }(replayQueue)
        case Left(reason) =>
          progressReporter.replayFailed(hour)
          val outcome = HourOutcome(
            hour = hour,
            summary = failedSummary(
              hour = hour,
              session = session,
              reason = reason,
              runs = expectedRuns.getOrElse(hour, 0L)
            ),
            manifest = None,
            fromStore = false
          )
          Future.successful(finish(outcome = outcome, progress = progress))
      }(ExecutionContext.parasitic)
    }
    try Await.result(collect(pending)(replayQueue), Duration.Inf)
    finally {
      progressReporter.stop()
      syncPool.shutdown()
      replayPool.shutdown()
    }
  }

  private def collect[A](pending: Vector[Future[A]])(implicit queue: ExecutionContext): Future[Vector[A]] =
    Future.sequence(pending)

  // The hours that this session pulls, with the runs that the pre-check counted.
  private def runsToPull(hours: Vector[HourId], expectedRuns: Map[HourId, Long]): Map[HourId, Long] =
    hours.filterNot(hour => packReader.exists(dataLayout.packDirectory(hour)))
      .map(hour => hour -> expectedRuns.getOrElse(hour, 0L)).toMap

  // The runs that the replay of an hour will go through: the list of the middle loop when there is one,
  // then the pack when it is in the store, and the count of the pre-check for an hour that is still to pull.
  private def runsToReplay(hour: HourId, session: String, expectedRuns: Map[HourId, Long]): Long = {
    val wanted = dataLayout.unitDirectory(session = session, hour = hour).resolve(DataLayout.WantedFile)
    Try(Files.readAllLines(wanted).size.toLong).toOption
      .orElse(Some(dataLayout.packDirectory(hour)).filter(packReader.exists).flatMap(packReader.manifest(_).toOption)
        .map(_.runs))
      .getOrElse(expectedRuns.getOrElse(hour, 0L))
  }

  // The sync step of an hour, unless its pack is in the store already. The reporter hears how the pull ended.
  private def pull(
      hour: HourId,
      session: String,
      replayOptions: ReplayOptions
  )(queue: ExecutionContext): Future[Either[String, Unit]] = {
    val pack = dataLayout.packDirectory(hour)
    if (packReader.exists(pack)) Future.successful(Right(()))
    else
      Future {
        val pulled =
          workerLauncher.run(step = Scheduler.SyncStep, hour = hour, session = session, replayOptions = replayOptions)
        pulled.flatMap(_ => packReader.manifest(pack).left.map(_.message)).fold(
          _ => progressReporter.pullFailed(hour),
          manifest => progressReporter.pulled(hour = hour, manifest = manifest)
        )
        pulled
      }(queue)
  }

  private def replay(
      hour: HourId,
      session: String,
      expectedRuns: Map[HourId, Long],
      finished: Option[UnitSummary],
      replayOptions: ReplayOptions
  ): HourOutcome = {
    val pack = dataLayout.packDirectory(hour)
    val manifest = packReader.manifest(pack).toOption
    janitor.markUsed(pack)
    val summary = finished.getOrElse {
      val replayed = workerLauncher
        .run(step = Scheduler.ReplayStep, hour = hour, session = session, replayOptions = replayOptions)
        .flatMap(_ =>
          resultsReader.summary(session = session, hour = hour).toRight("the replay worker wrote no summary")
        )
      replayed.fold(
        _ => progressReporter.replayFailed(hour),
        ended => progressReporter.replayed(hour = hour, runs = ended.runs, replayMs = math.max(1L, ended.replayMs))
      )
      replayed.fold(
        reason =>
          failedSummary(
            hour = hour,
            session = session,
            reason = reason,
            runs = manifest.fold(expectedRuns.getOrElse(hour, 0L))(_.runs)
          ),
        identity
      )
    }
    // R15: without a store, the pack is deleted as soon as its replay ended, whatever the outcome.
    if (replaySettings.retainPacks) () else PackWriter.deleteTree(pack)
    HourOutcome(
      hour = hour,
      summary = summary,
      manifest = manifest,
      fromStore = resultsReader.fromStore(session = session, hour = hour)
    )
  }

  // Counting the hour and printing its line is one step, so the lines come in the order of their numbers.
  // The line of a failed hour has the reason at its end, where the panel would cut it off. So the panel gets the
  // line that a failed pull of `replaySync` prints.
  private def finish(outcome: HourOutcome, progress: Scheduler.Progress): HourOutcome = progress.synchronized {
    val text = progress.line(outcome)
    outcome.summary.failure match {
      case Some(reason) => progressReporter.line(text = text, onPanel = failed(hour = outcome.hour, reason = reason))
      case None => progressReporter.line(text)
    }
    outcome
  }

  private def failed(hour: HourId, reason: String): String = s"hour ${hour.key} FAILED: $reason"

  // A failed hour leaves its summary on disk too, so that the reports can be written again later with the hour in
  // them. Resume ignores a summary that is not done, and runs the hour again.
  private def failedSummary(hour: HourId, session: String, reason: String, runs: Long): UnitSummary = {
    val summary = UnitSummary.failed(hour = hour, reason = reason, expectedRuns = runs)
    Try {
      val directory = dataLayout.unitDirectory(session = session, hour = hour)
      Files.createDirectories(directory)
      Files.writeString(directory.resolve(DataLayout.UnitFile), summary.asJson.noSpaces)
    }.failed.foreach(error => log.warn(s"cannot write the summary of the failed hour ${hour.key}: $error"))
    summary
  }
}

object Scheduler {
  val SyncStep: String = Stage.Pull.step
  val ReplayStep: String = Stage.Replay.step

  private final class Progress(total: Int) {
    private val done = new AtomicInteger(0)
    private val runs = new AtomicLong(0)
    private val counts = Verdict.all.map(verdict => verdict -> new AtomicLong(0)).toMap

    def line(outcome: HourOutcome): String = {
      runs.addAndGet(outcome.summary.runs)
      Verdict.all.foreach(verdict => counts(verdict).addAndGet(outcome.summary.verdicts.getOrElse(verdict.name, 0L)))
      val shares = Verdict.all.map { verdict =>
        f"${verdict.title.toLowerCase(Locale.ROOT)} ${counts(verdict).get * 100.0 / math.max(1L, runs.get)}%.2f%%"
      }
      val state = outcome.summary.failure.fold("")(reason => s" · FAILED: $reason")
      f"hour ${outcome.hour.key} done (${done.incrementAndGet()}%d/$total%d) · ${runs.get}%,d runs · ${shares.mkString(" · ")}$state"
    }
  }
}

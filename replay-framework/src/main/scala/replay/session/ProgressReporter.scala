package replay.session

import com.google.inject.Inject
import com.google.inject.Singleton
import java.time.Clock
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import replay.config.ReplayOptions
import replay.config.ReplaySettings
import replay.logging.Logging
import replay.model.HourId
import replay.progress.HourDone
import replay.progress.HourMovesAgain
import replay.progress.HourReading
import replay.progress.HourStalled
import replay.logging.SessionLog
import replay.progress.PanelChange
import replay.progress.PanelFrame
import replay.progress.PanelStage
import replay.progress.PanelState
import replay.progress.PanelTerminal
import replay.progress.ProgressLines
import replay.progress.ProgressPanel
import replay.progress.ProgressReader
import replay.progress.ProgressView
import replay.progress.Stage
import replay.progress.StageHistory
import replay.progress.StageReading
import replay.progress.StageView
import replay.store.PackManifest
import scala.util.Try

// R16, in the scheduler JVM: on a timer it reads what the workers report, and prints the progress of the session.
// It is the one printer of progress lines and hour lines, so the lines of a heartbeat always stay together.
// The live panel: when Gradle passes a screen on, it draws the same progress as one screen on a second, shorter
// timer, in place on the terminal of the session. The lines then go to the file of the session only, until the last
// screen is drawn. See docs/7-live-progress.md, section 7.12.
// R12: it only reads the workers, and a read or a screen that fails never stops the session.
@Singleton
class ProgressReporter @Inject() (
    replaySettings: ReplaySettings,
    replayOptions: ReplayOptions,
    clock: Clock,
    workerLauncher: WorkerLauncher,
    progressReader: ProgressReader,
    progressView: ProgressView,
    progressLines: ProgressLines,
    progressPanel: ProgressPanel,
    panelFrame: PanelFrame,
    panelTerminal: PanelTerminal,
    sessionLog: SessionLog
) extends Logging {

  import ProgressReporter.Watched

  // The first lines come early, so that the engineer sees at once that the session moves.
  private val FirstReadMs = 5000L
  private val panelIntervalMs = replaySettings.progress.panelIntervalMs
  // The panel shows this many of the last lines that said that something changed.
  private val MaxChanges = 3

  private var watched: Option[Watched] = None
  private var timer: Option[ScheduledExecutorService] = None

  // The window has every hour of the session, also those that need no work. toPull and toReplay hold the runs that
  // are expected of every hour of the stage.
  def start(
      session: String,
      window: Vector[HourId],
      toPull: Map[HourId, Long],
      toReplay: Map[HourId, Long]
  ): Unit = synchronized {
    watched = Some(
      Watched(
        session = session,
        window = window,
        startedAtMs = clock.millis(),
        planned = Map(Stage.Pull -> toPull, Stage.Replay -> toReplay),
        done = Stage.all.map(stage => stage -> Vector.empty[HourDone]).toMap,
        failed = Stage.all.map(stage => stage -> Set.empty[HourId]).toMap,
        histories = Stage.all.map(stage => stage -> StageHistory.empty).toMap,
        views = Map.empty,
        changes = Vector.empty
      )
    )
    val readIntervalMs = replaySettings.progress.readIntervalSeconds * 1000L
    val scheduled = Executors.newSingleThreadScheduledExecutor { (task: Runnable) =>
      val thread = new Thread(task, "replay-progress")
      thread.setDaemon(true)
      thread
    }
    scheduled.scheduleAtFixedRate(
      () => {
        Try(read(clock.millis()))
        ()
      },
      math.min(FirstReadMs, readIntervalMs),
      readIntervalMs,
      TimeUnit.MILLISECONDS
    )
    if (onTerminal) {
      // The lines before the panel are printed, and the terminal is cleared after them: both go to the same stream.
      sessionLog.leaveTerminal()
      Try(panelTerminal.write(panelFrame.clear))
      // The first screen is there when the session starts, and not only after the first interval.
      Try(draw(atMs = clock.millis(), ended = false))
      scheduled.scheduleAtFixedRate(
        () => {
          Try(draw(atMs = clock.millis(), ended = false))
          ()
        },
        panelIntervalMs,
        panelIntervalMs,
        TimeUnit.MILLISECONDS
      )
    } else if (hasPanel) log.info(progressLines.livePanel)
    timer = Some(scheduled)
  }

  // The last screen says that the session has ended. It stays on the terminal, and the lines that the command
  // prints after it come under it. The first of them says where the lines of the session are.
  def stop(): Unit = synchronized {
    timer.foreach(_.shutdown())
    timer = None
    if (onTerminal) {
      Try(draw(atMs = clock.millis(), ended = true))
      sessionLog.backToTerminal()
      watched.foreach(now => log.info(progressLines.sessionLog(sessionLog.file(now.session).toString)))
    }
    watched = None
  }

  // A session with nothing to pull and nothing to replay ends at once, and has nothing to show.
  private def hasPanel: Boolean = panelIntervalMs > 0 && watched.exists(_.planned.values.exists(_.nonEmpty))

  // The panel is drawn only when Gradle passes it on to the terminal. Without that the session prints its lines.
  private def onTerminal: Boolean = hasPanel && replayOptions.drawsInPlace

  // The pack of this hour is in the store.
  def pulled(hour: HourId, manifest: PackManifest): Unit = synchronized {
    val done = HourDone(
      hour = hour,
      runs = manifest.runs,
      bytes = manifest.rawBytes,
      workMs = math.max(1L, manifest.syncMs)
    )
    watched = watched.map(_.ended(stage = Stage.Pull, hour = done))
    watched.foreach { now =>
      line(
        progressLines.pulled(
          hour = hour,
          manifest = manifest,
          order = now.done(Stage.Pull).size,
          total = now.planned(Stage.Pull).size
        )
      )
    }
  }

  def pullFailed(hour: HourId): Unit = synchronized {
    watched = watched.map(_.failedAt(stage = Stage.Pull, hour = hour))
  }

  // replayMs is 0 for an hour that a resumed session finds finished: no worker of this session replayed it.
  def replayed(hour: HourId, runs: Long, replayMs: Long): Unit = synchronized {
    watched = watched.map(_.ended(
      stage = Stage.Replay,
      hour = HourDone(hour = hour, runs = runs, bytes = 0L, workMs = replayMs)
    ))
  }

  def replayFailed(hour: HourId): Unit = synchronized {
    watched = watched.map(_.failedAt(stage = Stage.Replay, hour = hour))
  }

  // A line of the session that must not come between the lines of a heartbeat. It says that something changed, so
  // the panel shows it too.
  def line(text: String): Unit = line(text = text, onPanel = text)

  // The panel cuts a line at its width. A line whose end must not be lost there has a shorter form for the panel.
  def line(text: String, onPanel: String): Unit = synchronized {
    log.info(text)
    changed(text = onPanel, atMs = clock.millis())
  }

  // One read of every progress file. The timer calls it. A change of an hour is always printed, and the totals of
  // the stage that the session waits for are printed when the progress lines are turned on.
  private[session] def read(atMs: Long): Unit = synchronized {
    watched.foreach { now =>
      val running = workerLauncher.runningWorkers.filter(_.session == now.session)
      val stepped = Stage.all.map { stage =>
        stage -> progressView.next(
          history = now.histories(stage),
          reading = reading(now = now, stage = stage, running = running, atMs = atMs)
        )
      }
      val views = stepped.map { case (_, (_, view)) => view }
      watched = Some(
        now.copy(
          histories = stepped.map { case (stage, (history, _)) => stage -> history }.toMap,
          views = views.map(view => view.stage -> view).toMap
        )
      )
      views.flatMap(_.events).foreach {
        case stalled: HourStalled =>
          val text = progressLines.stalled(stalled)
          log.warn(text)
          changed(text = text, atMs = atMs)
        case again: HourMovesAgain =>
          val text = progressLines.movesAgain(again)
          log.info(text)
          changed(text = text, atMs = atMs)
      }
      if (replaySettings.progress.intervalSeconds > 0)
        views.find(view => now.left(view.stage) > 0).foreach(heartbeat)
    }
  }

  private def heartbeat(view: StageView): Unit = {
    log.info(progressLines.totals(view))
    progressLines.inFlight(view).foreach(line => log.info(line))
  }

  // One screen of the panel, on the terminal. The timer calls it. The counts are those of now, and the speeds, the
  // time left and the state of every hour are those of the last read.
  private[session] def draw(atMs: Long, ended: Boolean): Unit = synchronized {
    watched.filter(_ => onTerminal).foreach { now =>
      val running = workerLauncher.runningWorkers.filter(_.session == now.session)
      val stages = Stage.all.map { stage =>
        stage -> PanelStage(
          view = progressView.refresh(
            last = now.views.get(stage),
            reading = reading(now = now, stage = stage, running = running, atMs = atMs)
          ),
          planned = now.planned(stage).keySet,
          done = now.done(stage).map(_.hour).toSet,
          failed = now.failed(stage)
        )
      }.toMap
      val screen = progressPanel.screen(
        PanelState(
          session = now.session,
          window = now.window,
          startedAtMs = now.startedAtMs,
          atMs = atMs,
          pull = stages(Stage.Pull),
          replay = stages(Stage.Replay),
          changes = now.changes,
          ended = ended
        )
      )
      panelTerminal.write(panelFrame.draw(screen))
    }
  }

  private def changed(text: String, atMs: Long): Unit =
    watched =
      watched.map(now => now.copy(changes = (PanelChange(atMs = atMs, text = text) +: now.changes).take(MaxChanges)))

  private def reading(now: Watched, stage: Stage, running: Vector[RunningWorker], atMs: Long): StageReading = {
    val planned = now.planned(stage)
    val done = now.done(stage)
    val inFlight = running.filter(_.step == stage.step).map { worker =>
      HourReading(
        hour = worker.hour,
        startedAtMs = worker.startedAtMs,
        expectedRuns = planned.getOrElse(worker.hour, 0L),
        progress = progressReader.read(session = now.session, hour = worker.hour, step = stage.step, pid = worker.pid)
      )
    }
    val started = done.map(_.hour).toSet ++ now.failed(stage) ++ inFlight.map(_.hour)
    // An hour that is done counts with the runs it really had, the others with the runs that are expected.
    val expected = planned -- done.map(_.hour)
    StageReading(
      stage = stage,
      atMs = atMs,
      hoursTotal = planned.size,
      hoursFailed = now.failed(stage).size,
      runsTotal = done.map(_.runs).sum + expected.values.sum,
      runsWaiting = (planned -- started).values.sum,
      done = done,
      inFlight = inFlight
    )
  }
}

object ProgressReporter {

  // What the reporter knows about the session it watches.
  // The views are those of the last read, and the changes are the newest first. Both are for the panel.
  private final case class Watched(
      session: String,
      window: Vector[HourId],
      startedAtMs: Long,
      planned: Map[Stage, Map[HourId, Long]],
      done: Map[Stage, Vector[HourDone]],
      failed: Map[Stage, Set[HourId]],
      histories: Map[Stage, StageHistory],
      views: Map[Stage, StageView],
      changes: Vector[PanelChange]
  ) {
    def ended(stage: Stage, hour: HourDone): Watched =
      copy(done = done.updated(stage, done(stage).filterNot(_.hour == hour.hour) :+ hour))

    def failedAt(stage: Stage, hour: HourId): Watched = copy(failed = failed.updated(stage, failed(stage) + hour))

    // The hours of a stage that are neither done nor failed. The heartbeat shows the first stage that has some.
    def left(stage: Stage): Int = planned(stage).size - done(stage).size - failed(stage).size
  }
}

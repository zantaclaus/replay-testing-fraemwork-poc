package replay.session

import java.nio.file.Paths
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Level
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import org.mockito.Mockito.atLeastOnce
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.Millis
import org.scalatest.time.Seconds
import org.scalatest.time.Span
import org.scalatest.wordspec.AnyWordSpec
import replay.TestLog
import replay.TestSettings
import replay.config.ReplayOptions
import replay.logging.SessionLog
import replay.model.HourId
import replay.model.UnitProgress
import replay.progress.PanelFrame
import replay.progress.PanelTerminal
import replay.progress.ProgressLines
import replay.progress.ProgressPanel
import replay.progress.ProgressReader
import replay.progress.ProgressView
import replay.store.PackManifest

class ProgressReporterSpec extends AnyWordSpec with Matchers with Eventually {

  private val Session = "20261202-172113-b783"
  private val Start = 1796232000000L
  private val first = HourId.parse("2026112712").toOption.get
  private val second = first.next
  private val third = second.next

  implicit override val patienceConfig: PatienceConfig =
    PatienceConfig(
      timeout = Span(length = 20, units = Seconds),
      interval = Span(length = 10, units = Millis)
    )

  // A moment of the session, in seconds after its start.
  private def at(seconds: Long): Long = Start + seconds * 1000

  private def manifest(hour: HourId, runs: Long): PackManifest = PackManifest(
    schemaVersion = PackManifest.SchemaVersion,
    agent = "agent-a",
    hour = hour.key,
    runs = runs,
    rawBytes = runs * 1000000,
    packBytes = runs * 200000,
    queries = 5,
    syncMs = 198000,
    createdAt = "2026-12-02T17:24:35Z"
  )

  // The clock of the reporter: it says when the session began, and when a line of the session was printed.
  private final class HandClock extends Clock {
    private val nowMs = new AtomicLong(Start)

    def set(atMs: Long): Unit = nowMs.set(atMs)

    override def getZone: ZoneId = ZoneOffset.UTC
    override def withZone(zone: ZoneId): Clock = this
    override def instant(): Instant = Instant.ofEpochMilli(nowMs.get)
  }

  // The first line of a screen of this session: it began at 17:20:00, and its window is three hours.
  private def top(clock: String): String = {
    val left = s"session $Session · 2026112712 to 2026112715 (3 hours)"
    left + " " * (110 - left.length - clock.length) + clock
  }

  private val Rule = "-" * 110
  private val ReplayMarks =
    "            # replayed   r replaying   = in the store   p pulling   . waiting   ! stalled   x failed"

  // How the Gradle task says that Gradle passes a screen on, and one of the ways in which it does not.
  private val QuietAndPlain = Map("gradleConsole" -> "Plain", "gradleLogLevel" -> "QUIET")
  private val NotQuiet = Map("gradleConsole" -> "Plain", "gradleLogLevel" -> "LIFECYCLE")
  // What the mock of the frame gives for the two things that the reporter writes to the terminal.
  private val Clear = "<an empty terminal>"
  private val Frame = "<a screen, drawn in place>"
  private val LogFile = Paths.get("/data/sessions").resolve(Session).resolve("console.log")

  // A reporter whose clock the spec moves by hand: every read and every screen is called here, with the time it
  // should believe. Its own timer for the panel would fire after an hour. The launcher, the files, the terminal and
  // the file of the lines are mocks. The numbers and the text are the real ones.
  private final class Fixture(options: Map[String, String], gradle: Map[String, String]) {
    // Most cases are about a session whose panel is on the terminal.
    def this(options: Map[String, String]) = this(options = options, gradle = QuietAndPlain)

    private val settings = TestSettings.load(Map("progress.panelIntervalMs" -> "3600000") ++ options)
    private val lines = new ProgressLines()
    val clock = new HandClock
    val workerLauncher: WorkerLauncher = mock(classOf[WorkerLauncher])
    val progressReader: ProgressReader = mock(classOf[ProgressReader])
    val panelFrame: PanelFrame = mock(classOf[PanelFrame])
    val panelTerminal: PanelTerminal = mock(classOf[PanelTerminal])
    val sessionLog: SessionLog = mock(classOf[SessionLog])
    val reporter = new ProgressReporter(
      replaySettings = settings,
      replayOptions = ReplayOptions(Map("agent" -> "sample") ++ gradle),
      clock = clock,
      workerLauncher = workerLauncher,
      progressReader = progressReader,
      progressView = new ProgressView(settings),
      progressLines = lines,
      progressPanel = new ProgressPanel(replaySettings = settings, progressLines = lines),
      panelFrame = panelFrame,
      panelTerminal = panelTerminal,
      sessionLog = sessionLog
    )
    doReturn(Vector.empty).when(workerLauncher).runningWorkers
    doReturn(Clear).when(panelFrame).clear
    doReturn(Frame).when(panelFrame).draw(any(classOf[Vector[String]]))
    doReturn(LogFile).when(sessionLog).file(Session)

    // The workers that run right now, and when they began. Each has the number of its hour as its process id.
    def running(startedSeconds: Long, workers: Vector[(String, HourId)]): Unit = {
      doReturn(
        workers.map { case (step, hour) =>
          RunningWorker(
            step = step,
            hour = hour,
            session = Session,
            pid = hour.key.toLong,
            startedAtMs = at(startedSeconds)
          )
        }
      ).when(workerLauncher).runningWorkers
      ()
    }

    // What the sync worker of an hour wrote one second before the read at `seconds`. A run is 1 MB.
    def pulling(hour: HourId, seconds: Long, runsDone: Long, bytes: Long): Unit = {
      val file = UnitProgress(
        step = "sync",
        hour = hour.key,
        pid = hour.key.toLong,
        at = at(seconds - 1),
        phase = UnitProgress.Pulling,
        runsTotal = 0L,
        runsDone = runsDone,
        bytesDone = runsDone * 1000000,
        rows = bytes / 50000,
        bytes = bytes
      )
      doReturn(Some(file)).when(progressReader).read(
        session = Session,
        hour = hour,
        step = "sync",
        pid = hour.key.toLong
      )
      ()
    }

    def replaying(hour: HourId, seconds: Long, runsTotal: Long, runsDone: Long): Unit = {
      val file = UnitProgress(
        step = "replay",
        hour = hour.key,
        pid = hour.key.toLong,
        at = at(seconds - 1),
        phase = UnitProgress.Replaying,
        runsTotal = runsTotal,
        runsDone = runsDone,
        bytesDone = 0L,
        rows = 0L,
        bytes = 0L
      )
      doReturn(Some(file)).when(progressReader).read(
        session = Session,
        hour = hour,
        step = "replay",
        pid = hour.key.toLong
      )
      ()
    }

    // What the reporter prints while `body` runs.
    def printed(body: => Unit): Vector[(Level, String)] = TestLog.of(classOf[ProgressReporter])(body)._2

    def read(seconds: Long): Vector[(Level, String)] = printed(reporter.read(at(seconds)))

    // The screen that the reporter drew last.
    def lastScreen: Vector[String] = {
      val drawn: ArgumentCaptor[Vector[String]] = ArgumentCaptor.forClass(classOf[Vector[String]])
      verify(panelFrame, atLeastOnce()).draw(drawn.capture())
      drawn.getValue
    }

    // The screen of the panel at a moment.
    def screen(seconds: Long): Vector[String] = {
      reporter.draw(atMs = at(seconds), ended = false)
      lastScreen
    }

    // A line of the session that is printed at a moment.
    def line(seconds: Long, text: String): Unit = {
      clock.set(at(seconds))
      reporter.line(text)
    }

    // The session is watched while `body` runs. Its own timer is stopped again before it reads for the first time.
    // The window is the three hours of the spec.
    def watching[A](toPull: Map[HourId, Long], toReplay: Map[HourId, Long])(body: => A): A = {
      reporter.start(session = Session, window = Vector(first, second, third), toPull = toPull, toReplay = toReplay)
      try body
      finally reporter.stop()
    }
  }

  private val everyHour = Map(first -> 10000L, second -> 12000L, third -> 8000L)

  "ProgressReporter" should {
    "print the totals of the pull, and a line with a bar for every hour in flight, at every read" in {
      val fixture = new Fixture(Map.empty)
      fixture.watching(toPull = everyHour, toReplay = everyHour) {
        fixture.running(startedSeconds = 0L, workers = Vector("sync" -> first, "sync" -> second))
        fixture.pulling(hour = first, seconds = 5, runsDone = 0L, bytes = 0L)
        fixture.pulling(hour = second, seconds = 5, runsDone = 0L, bytes = 0L)
        val begun = fixture.read(5)
        fixture.pulling(hour = first, seconds = 35, runsDone = 2000L, bytes = 2500000000L)
        fixture.pulling(hour = second, seconds = 35, runsDone = 0L, bytes = 1250000000L)
        val moving = fixture.read(35)

        // 3.75 GB in 35 s, with runs of 1 MB, is 107 runs/s. 28,000 runs are left, the third hour included.
        Vector(begun, moving) shouldBe Vector(
          Vector(
            Level.INFO -> "pulling     0 of 3 hours · 0 of 30,000 runs (0%) · 0.0 GB of rows · 0 MB/s · time left not known",
            Level.INFO -> "in flight   2026112712 [....................]   0%",
            Level.INFO -> "in flight   2026112713 [....................]   0%"
          ),
          Vector(
            Level.INFO -> ("pulling     0 of 3 hours · 2,000 of 30,000 runs (6%) · 3.5 GB of rows · 107 runs/s · " +
              "119 MB/s · about 4 min left"),
            Level.INFO -> "in flight   2026112712 [####................]  20%",
            Level.INFO -> "in flight   2026112713 [....................]   0%"
          )
        )
      }
    }

    "print that an hour is pulled, show the replay once no pull is left, and nothing once all is done" in {
      val fixture = new Fixture(Map.empty)
      fixture.watching(toPull = Map(first -> 10000L), toReplay = Map(first -> 10000L)) {
        fixture.running(startedSeconds = 0L, workers = Vector("sync" -> first))
        fixture.pulling(hour = first, seconds = 5, runsDone = 0L, bytes = 0L)
        val pulling = fixture.read(5)
        fixture.running(startedSeconds = 0L, workers = Vector.empty)
        val pulled =
          fixture.printed(fixture.reporter.pulled(hour = first, manifest = manifest(hour = first, runs = 10000L)))
        fixture.running(startedSeconds = 210L, workers = Vector("replay" -> first))
        fixture.replaying(hour = first, seconds = 215, runsTotal = 10000L, runsDone = 150L)
        val replaying = fixture.read(215)
        fixture.running(startedSeconds = 0L, workers = Vector.empty)
        fixture.reporter.replayed(hour = first, runs = 10000L, replayMs = 40000L)
        val done = fixture.read(245)

        Vector(pulling, pulled, replaying, done) shouldBe Vector(
          Vector(
            Level.INFO -> "pulling     0 of 1 hours · 0 of 10,000 runs (0%) · 0.0 GB of rows · 0 MB/s · time left not known",
            Level.INFO -> "in flight   2026112712 [....................]   0%"
          ),
          Vector(
            Level.INFO -> "hour 2026112712 pulled (1/1) · 10,000 runs · 9.31 GB of rows into 1.86 GB (5.0x) · 3m 18s"
          ),
          Vector(
            Level.INFO -> "replaying   0 of 1 hours · 150 of 10,000 runs (1%) · time left not known",
            Level.INFO -> "in flight   2026112712 [....................]   1%"
          ),
          Vector.empty
        )
      }
    }

    "warn once when an hour stalls, keep showing how long it is silent, and say when it moves again" in {
      val fixture = new Fixture(Map.empty)
      fixture.watching(toPull = Map(first -> 10000L), toReplay = Map.empty) {
        fixture.running(startedSeconds = 0L, workers = Vector("sync" -> first))
        fixture.pulling(hour = first, seconds = 5, runsDone = 0L, bytes = 0L)
        fixture.read(5)
        // The worker goes on writing its file every time, and from 35 s on the file counts nothing new.
        val silent = Vector(35L, 65L, 95L, 125L, 155L, 185L).map { seconds =>
          fixture.pulling(hour = first, seconds = seconds, runsDone = 2000L, bytes = 2500000000L)
          fixture.read(seconds)
        }
        fixture.pulling(hour = first, seconds = 215, runsDone = 4000L, bytes = 4500000000L)
        val again = fixture.read(215)

        silent.map(_.filterNot { case (_, line) => line.startsWith("pulling") }) shouldBe Vector(
          Vector(Level.INFO -> "in flight   2026112712 [####................]  20%"),
          Vector(Level.INFO -> "in flight   2026112712 [####................]  20% quiet 30 s"),
          Vector(Level.INFO -> "in flight   2026112712 [####................]  20% quiet 1m 00s"),
          Vector(Level.INFO -> "in flight   2026112712 [####................]  20% quiet 1m 30s"),
          Vector(
            Level.WARNING -> ("hour 2026112712 pull STALLED · no new data for 2m 00s at 2,000 of 10,000 runs · " +
              "the worker answers, the warehouse sends nothing · the tool keeps waiting"),
            Level.INFO -> "in flight   2026112712 [####................]  20% STALLED 2m 00s"
          ),
          Vector(Level.INFO -> "in flight   2026112712 [####................]  20% STALLED 2m 30s")
        )
        // Only the stalled hour is left, so no time can be given. The speed is that of the last 2 minutes.
        silent.last.head shouldBe Level.INFO ->
          ("pulling     0 of 1 hours · 2,000 of 10,000 runs (20%) · 2.3 GB of rows · 0 runs/s · 0 MB/s · " +
            "time left not known (1 hour stalled)")
        again shouldBe Vector(
          Level.INFO -> "hour 2026112712 pull moves again after 2m 30s without data",
          Level.INFO -> ("pulling     0 of 1 hours · 4,000 of 10,000 runs (40%) · 4.2 GB of rows · 17 runs/s · " +
            "64 MB/s · about 6 min left"),
          Level.INFO -> "in flight   2026112712 [########............]  40%"
        )
      }
    }

    "show a stalled hour on the panel: its word, its mark on the map, and the warning with its time" in {
      val fixture = new Fixture(Map.empty)
      fixture.watching(toPull = Map(first -> 10000L), toReplay = Map.empty) {
        fixture.running(startedSeconds = 0L, workers = Vector("sync" -> first))
        Vector(5L, 35L, 65L, 95L, 125L, 155L).foreach { seconds =>
          fixture.pulling(hour = first, seconds = seconds, runsDone = 2000L, bytes = 2500000000L)
          fixture.read(seconds)
        }

        // The hour stalled at the read of 125 s, which was at 17:22:05. Its line is cut at the width of the panel.
        // The session only pulls, and the other two hours of the window were in the store before.
        fixture.screen(160) shouldBe Vector(
          top("17:22:40 · 2m 40s"),
          Rule,
          "pulling     [####................]  20%   time left not known (1 hour stalled) · 0 runs/s · 0 MB/s",
          "            0 of 1 hours · 2,000 of 10,000 runs (20%) · 2.3 GB of rows",
          "in flight   2026112712 [####................]  20%   2,000 of 10,000 runs   STALLED 2m 30s",
          "",
          "changes     17:22:05  hour 2026112712 pull STALLED · no new data for 2m 00s at 2,000 of 10,000 runs · the work",
          "",
          "hours       00     06     12     18",
          "20261127                  !##",
          "            # in the store   p pulling   . waiting   ! stalled   x failed"
        )
      }
    }

    "take the terminal when Gradle passes a screen on: the lines leave it, it is emptied, and the first screen " +
      "is drawn at once" in {
        val fixture = new Fixture(Map.empty)
        val printed = fixture.printed {
          fixture.reporter.start(
            session = Session,
            window = Vector(first, second, third),
            toPull = Map(second -> 12000L, third -> 8000L),
            toReplay = everyHour
          )
        }

        try {
          printed shouldBe Vector.empty
          val order = Mockito.inOrder(fixture.sessionLog, fixture.panelTerminal)
          order.verify(fixture.sessionLog).leaveTerminal()
          order.verify(fixture.panelTerminal).write(Clear)
          order.verify(fixture.panelTerminal).write(Frame)
          order.verifyNoMoreInteractions()
          fixture.lastScreen shouldBe Vector(
            top("17:20:00 · 0 s"),
            Rule,
            "pulling     [....................]   0%   time left not known · 0 MB/s",
            "            0 of 2 hours · 0 of 20,000 runs (0%) · 0.0 GB of rows",
            "",
            "replaying   [....................]   0%   time left not known",
            "            0 of 3 hours · 0 of 30,000 runs (0%)",
            "",
            "changes     none yet",
            "",
            "hours       00     06     12     18",
            "20261127                  =..",
            ReplayMarks
          )
        } finally fixture.reporter.stop()
      }

    "print its lines, and say how to get the live panel, when Gradle would not pass a screen on" in {
      val fixture = new Fixture(options = Map.empty, gradle = NotQuiet)
      val printed = fixture.printed {
        fixture.reporter.start(
          session = Session,
          window = Vector(first, second, third),
          toPull = Map(second -> 12000L, third -> 8000L),
          toReplay = everyHour
        )
        fixture.reporter.draw(atMs = at(5), ended = false)
        fixture.reporter.stop()
      }

      printed shouldBe Vector(
        Level.INFO -> "live panel  start with ./gradlew -q --console=plain to see this session on one screen"
      )
      verifyNoInteractions(fixture.panelTerminal, fixture.sessionLog)
    }

    "not draw for a command that no Gradle task started, because it cannot know its terminal" in {
      val fixture = new Fixture(options = Map.empty, gradle = Map.empty)
      val printed = fixture.printed {
        fixture.reporter.start(
          session = Session,
          window = Vector(first),
          toPull = Map(first -> 10000L),
          toReplay = Map.empty
        )
        fixture.reporter.stop()
      }

      printed.map(_._2.take(12)) shouldBe Vector("live panel  ")
      verifyNoInteractions(fixture.panelTerminal, fixture.sessionLog)
    }

    "go on when a screen cannot be drawn, and still give the terminal back" in {
      val fixture = new Fixture(Map.empty)
      doThrow(new IllegalStateException("the terminal is gone")).when(fixture.panelTerminal).write(anyString())

      fixture.reporter.start(
        session = Session,
        window = Vector(first),
        toPull = Map(first -> 10000L),
        toReplay = Map.empty
      )
      fixture.reporter.stop()

      val order = Mockito.inOrder(fixture.sessionLog)
      order.verify(fixture.sessionLog).leaveTerminal()
      order.verify(fixture.sessionLog).backToTerminal()
    }

    "draw the counts of now between two reads, with the speeds and the time left of the last read" in {
      val fixture = new Fixture(Map.empty)
      fixture.watching(toPull = everyHour, toReplay = everyHour) {
        fixture.running(startedSeconds = 0L, workers = Vector("sync" -> first, "sync" -> second))
        fixture.pulling(hour = first, seconds = 5, runsDone = 0L, bytes = 0L)
        fixture.pulling(hour = second, seconds = 5, runsDone = 0L, bytes = 0L)
        fixture.read(5)
        fixture.pulling(hour = first, seconds = 35, runsDone = 2000L, bytes = 2500000000L)
        fixture.pulling(hour = second, seconds = 35, runsDone = 0L, bytes = 1250000000L)
        fixture.read(35)
        // Six seconds after the read, the first hour has a batch more and both have more bytes.
        fixture.pulling(hour = first, seconds = 41, runsDone = 4000L, bytes = 4000000000L)
        fixture.pulling(hour = second, seconds = 41, runsDone = 0L, bytes = 1500000000L)

        fixture.screen(41) shouldBe Vector(
          top("17:20:41 · 41 s"),
          Rule,
          "pulling     [##..................]  13%   about 4 min left · 107 runs/s · 119 MB/s",
          "            0 of 3 hours · 4,000 of 30,000 runs (13%) · 5.1 GB of rows",
          "in flight   2026112712 [########............]  40%   4,000 of 10,000 runs",
          "            2026112713 [....................]   0%   0 of 12,000 runs",
          "",
          "replaying   [....................]   0%   waiting for the pull",
          "            0 of 3 hours · 0 of 30,000 runs (0%)",
          "",
          "changes     none yet",
          "",
          "hours       00     06     12     18",
          "20261127                  pp.",
          ReplayMarks
        )
      }
    }

    "show how every hour of the window stands, and the last three lines of the session with their times" in {
      val fixture = new Fixture(Map.empty)
      fixture.watching(toPull = Map(second -> 12000L, third -> 8000L), toReplay = everyHour) {
        // The first hour was in the store and is replayed. The second is pulled and its replay runs. The pull of
        // the third hour failed.
        fixture.reporter.replayed(hour = first, runs = 10000L, replayMs = 40000L)
        fixture.line(seconds = 50, text = "hour 2026112712 done (1/3) · 10,000 runs · match 100.00%")
        fixture.clock.set(at(66))
        fixture.reporter.pulled(hour = second, manifest = manifest(hour = second, runs = 12000L))
        fixture.reporter.pullFailed(third)
        fixture.reporter.replayFailed(third)
        // The line of a failed hour has its reason at the end. The panel shows the short form that comes with it.
        fixture.clock.set(at(71))
        fixture.reporter.line(
          text = "hour 2026112714 done (2/3) · 18,000 runs · match 55.56% · FAILED: the sync worker exited with code 1",
          onPanel = "hour 2026112714 FAILED: the sync worker exited with code 1, see sync.log"
        )
        fixture.running(startedSeconds = 67L, workers = Vector("replay" -> second))
        fixture.replaying(hour = second, seconds = 75, runsTotal = 12000L, runsDone = 900L)

        fixture.screen(75) shouldBe Vector(
          top("17:21:15 · 1m 15s"),
          Rule,
          "pulling     [############........]  60%   done",
          "            1 of 2 hours · 1 failed · 12,000 of 20,000 runs (60%) · 11.2 GB of rows",
          "",
          "replaying   [#######.............]  36%   time left not known",
          "            1 of 3 hours · 1 failed · 10,900 of 30,000 runs (36%)",
          "in flight   2026112713 [#...................]   7%   900 of 12,000 runs",
          "",
          "changes     17:21:11  hour 2026112714 FAILED: the sync worker exited with code 1, see sync.log",
          "            17:21:06  hour 2026112713 pulled (1/2) · 12,000 runs · 11.18 GB of rows into 2.24 GB (5.0x) · 3m 1",
          "            17:20:50  hour 2026112712 done (1/3) · 10,000 runs · match 100.00%",
          "",
          "hours       00     06     12     18",
          "20261127                  #rx",
          ReplayMarks
        )
      }
    }

    "draw a last screen that says that the session has ended, then give the terminal back and say where the " +
      "lines are" in {
        val fixture = new Fixture(Map.empty)
        fixture.reporter.start(
          session = Session,
          window = Vector(first, second, third),
          toPull = Map.empty,
          toReplay = Map(first -> 10000L)
        )
        fixture.reporter.replayed(hour = first, runs = 10000L, replayMs = 40000L)
        fixture.clock.set(at(300))
        clearInvocations(fixture.panelTerminal, fixture.sessionLog)
        val printed = fixture.printed(fixture.reporter.stop())

        val order = Mockito.inOrder(fixture.panelTerminal, fixture.sessionLog)
        order.verify(fixture.panelTerminal).write(Frame)
        order.verify(fixture.sessionLog).backToTerminal()
        printed shouldBe Vector(
          Level.INFO -> s"lines       the lines of this session are in $LogFile"
        )
        fixture.lastScreen shouldBe Vector(
          top("17:25:00 · 5m 00s"),
          Rule,
          "replaying   [####################] 100%   done",
          "            1 of 1 hours · 10,000 of 10,000 runs (100%)",
          "",
          "changes     none yet",
          "",
          "hours       00     06     12     18",
          "20261127                  #==",
          ReplayMarks,
          "",
          "ended       17:25:00 · the session ran for 5m 00s"
        )
      }

    "draw no screen and print no line about the panel when the panel is turned off" in {
      val fixture = new Fixture(Map("progress.panelIntervalMs" -> "0"))
      val printed = fixture.printed {
        fixture.reporter.start(
          session = Session,
          window = Vector(first),
          toPull = Map(first -> 10000L),
          toReplay = Map.empty
        )
        fixture.reporter.stop()
      }

      printed shouldBe Vector.empty
      verifyNoInteractions(fixture.panelTerminal, fixture.sessionLog)
    }

    "draw no screen and print no line about the panel for a session that has no hour to pull or to replay" in {
      val fixture = new Fixture(Map.empty)
      val printed = fixture.printed {
        fixture.reporter.start(session = Session, window = Vector(first), toPull = Map.empty, toReplay = Map.empty)
        fixture.reporter.stop()
      }

      printed shouldBe Vector.empty
      verifyNoInteractions(fixture.panelTerminal, fixture.sessionLog)
    }

    "draw the screen on its own timer once it is started, and no more once it is stopped" in {
      val fixture = new Fixture(Map("progress.panelIntervalMs" -> "20"))

      fixture.reporter.start(
        session = Session,
        window = Vector(first),
        toPull = Map(first -> 10000L),
        toReplay = Map.empty
      )
      try eventually(verify(fixture.panelTerminal, Mockito.atLeast(5)).write(Frame))
      finally fixture.reporter.stop()
      clearInvocations(fixture.panelTerminal)
      Thread.sleep(200)

      verify(fixture.panelTerminal, never()).write(anyString())
    }

    "not warn after a read that comes much too late" in {
      val fixture = new Fixture(Map.empty)
      fixture.watching(toPull = Map(first -> 10000L), toReplay = Map.empty) {
        fixture.running(startedSeconds = 0L, workers = Vector("sync" -> first))
        fixture.pulling(hour = first, seconds = 5, runsDone = 0L, bytes = 0L)
        fixture.read(5)
        fixture.pulling(hour = first, seconds = 35, runsDone = 2000L, bytes = 2500000000L)
        fixture.read(35)
        fixture.pulling(hour = first, seconds = 65, runsDone = 2000L, bytes = 2500000000L)
        fixture.read(65)
        // The laptop slept for an hour. The worker slept too, and has written again since.
        fixture.pulling(hour = first, seconds = 3665, runsDone = 2000L, bytes = 2500000000L)
        val late = fixture.read(3665)

        late.map { case (level, line) => level -> line.take(9) } shouldBe
          Vector(Level.INFO -> "pulling  ", Level.INFO -> "in flight")
        late.last shouldBe Level.INFO -> "in flight   2026112712 [####................]  20% quiet 1m 00s"
      }
    }

    "print only the lines for changes when the progress lines are turned off" in {
      val fixture = new Fixture(Map("progressSeconds" -> "0"))
      fixture.watching(toPull = Map(first -> 10000L), toReplay = Map.empty) {
        fixture.running(startedSeconds = 0L, workers = Vector("sync" -> first))
        fixture.pulling(hour = first, seconds = 5, runsDone = 0L, bytes = 0L)
        val begun = fixture.read(5)
        // The files are still read every 30 seconds, so the hour stalls after four silent reads.
        val silent = Vector(35L, 65L, 95L, 125L, 155L).flatMap { seconds =>
          fixture.pulling(hour = first, seconds = seconds, runsDone = 2000L, bytes = 2500000000L)
          fixture.read(seconds)
        }
        val pulled =
          fixture.printed(fixture.reporter.pulled(hour = first, manifest = manifest(hour = first, runs = 10000L)))

        Vector(begun, silent, pulled) shouldBe Vector(
          Vector.empty,
          Vector(
            Level.WARNING -> ("hour 2026112712 pull STALLED · no new data for 2m 00s at 2,000 of 10,000 runs · " +
              "the worker answers, the warehouse sends nothing · the tool keeps waiting")
          ),
          Vector(
            Level.INFO -> "hour 2026112712 pulled (1/1) · 10,000 runs · 9.31 GB of rows into 1.86 GB (5.0x) · 3m 18s"
          )
        )
      }
    }

    "watch the replay too while it shows the pull" in {
      val fixture = new Fixture(Map.empty)
      fixture.watching(toPull = Map(second -> 12000L), toReplay = Map(first -> 10000L, second -> 12000L)) {
        fixture.running(startedSeconds = 0L, workers = Vector("sync" -> second, "replay" -> first))
        fixture.pulling(hour = second, seconds = 5, runsDone = 0L, bytes = 0L)
        fixture.replaying(hour = first, seconds = 5, runsTotal = 10000L, runsDone = 300L)
        fixture.read(5)
        // The pull goes on, and the replay worker writes its file without a run that ends.
        val later = Vector(35L, 65L, 95L, 125L).flatMap { seconds =>
          fixture.pulling(hour = second, seconds = seconds, runsDone = 0L, bytes = seconds * 10000000)
          fixture.replaying(hour = first, seconds = seconds, runsTotal = 10000L, runsDone = 300L)
          fixture.read(seconds)
        }

        later.filter { case (level, _) => level == Level.WARNING } shouldBe Vector(
          Level.WARNING -> ("hour 2026112712 replay STALLED · no new data for 2m 00s at 300 of 10,000 runs · " +
            "the worker answers, no run ends · the tool keeps waiting")
        )
        later.last shouldBe Level.INFO -> "in flight   2026112713 [....................]   0%"
      }
    }

    "count a failed hour on the line, and leave its runs out of what is still to do" in {
      val fixture = new Fixture(Map.empty)
      fixture.watching(toPull = everyHour, toReplay = Map.empty) {
        fixture.running(startedSeconds = 0L, workers = Vector("sync" -> second))
        fixture.pulling(hour = second, seconds = 5, runsDone = 0L, bytes = 0L)
        fixture.read(5)
        fixture.reporter.pullFailed(first)
        fixture.pulling(hour = second, seconds = 35, runsDone = 6000L, bytes = 7000000000L)

        // 7 GB in 35 s is 200 runs of 1 MB per second. 6,000 runs of the second hour and the third hour are left.
        fixture.read(35) shouldBe Vector(
          Level.INFO -> ("pulling     0 of 3 hours · 1 failed · 6,000 of 30,000 runs (20%) · 6.5 GB of rows · " +
            "200 runs/s · 223 MB/s · about 1 min left"),
          Level.INFO -> "in flight   2026112713 [##########..........]  50%"
        )
      }
    }

    "leave the workers of another session alone" in {
      val fixture = new Fixture(Map.empty)
      fixture.watching(toPull = Map(first -> 10000L), toReplay = Map.empty) {
        doReturn(
          Vector(RunningWorker(step = "sync", hour = first, session = "another", pid = 77L, startedAtMs = at(0)))
        ).when(fixture.workerLauncher).runningWorkers

        fixture.read(5) shouldBe Vector(
          Level.INFO -> "pulling     0 of 1 hours · 0 of 10,000 runs (0%) · 0.0 GB of rows · 0 MB/s · time left not known"
        )
        verify(fixture.progressReader, never()).read(session = "another", hour = first, step = "sync", pid = 77L)
      }
    }

    "print a line of the session as it is" in {
      val fixture = new Fixture(Map.empty)

      fixture.printed(fixture.reporter.line("hour 2026112712 done (1/8) · 10,254 runs · match 95.95%")) shouldBe
        Vector(Level.INFO -> "hour 2026112712 done (1/8) · 10,254 runs · match 95.95%")
    }

    "print a line that has a shorter form for the panel as it is, too" in {
      val fixture = new Fixture(Map.empty)

      fixture.printed(
        fixture.reporter.line(
          text = "hour 2026112712 done (1/8) · 10,254 runs · match 0.00% · FAILED: the sync worker exited with code 1",
          onPanel = "hour 2026112712 FAILED: the sync worker exited with code 1"
        )
      ) shouldBe Vector(
        Level.INFO -> "hour 2026112712 done (1/8) · 10,254 runs · match 0.00% · FAILED: the sync worker exited with code 1"
      )
    }

    "print nothing and draw no screen for a session it does not watch" in {
      val fixture = new Fixture(Map.empty)
      fixture.running(startedSeconds = 0L, workers = Vector("sync" -> first))

      fixture.printed {
        fixture.reporter.read(at(5))
        fixture.reporter.pulled(hour = first, manifest = manifest(hour = first, runs = 10000L))
        fixture.reporter.draw(atMs = at(5), ended = false)
      } shouldBe Vector.empty
      verifyNoInteractions(fixture.panelTerminal, fixture.sessionLog)
    }

    "read on its own timer once it is started, and no more once it is stopped" in {
      val fixture = new Fixture(Map("progressSeconds" -> "1"))

      fixture.reporter.start(
        session = Session,
        window = Vector(first),
        toPull = Map(first -> 10000L),
        toReplay = Map.empty
      )
      try eventually(verify(fixture.workerLauncher, Mockito.atLeast(3)).runningWorkers)
      finally fixture.reporter.stop()
      clearInvocations(fixture.workerLauncher)
      Thread.sleep(1500)

      verify(fixture.workerLauncher, never()).runningWorkers
    }
  }
}

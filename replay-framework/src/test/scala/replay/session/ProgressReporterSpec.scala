package replay.session

import java.util.logging.Level
import org.mockito.Mockito.atLeastOnce
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.Millis
import org.scalatest.time.Seconds
import org.scalatest.time.Span
import org.scalatest.wordspec.AnyWordSpec
import replay.TestLog
import replay.TestSettings
import replay.model.HourId
import replay.model.UnitProgress
import replay.progress.ProgressLines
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

  // A reporter whose clock the spec moves by hand: every read is called here, with the time it should believe.
  // The launcher and the files are mocks. The numbers and the text are the real ones.
  private final class Fixture(options: Map[String, String]) {
    private val settings = TestSettings.load(options)
    val workerLauncher: WorkerLauncher = mock(classOf[WorkerLauncher])
    val progressReader: ProgressReader = mock(classOf[ProgressReader])
    val reporter = new ProgressReporter(
      replaySettings = settings,
      workerLauncher = workerLauncher,
      progressReader = progressReader,
      progressView = new ProgressView(settings),
      progressLines = new ProgressLines(settings)
    )
    doReturn(Vector.empty).when(workerLauncher).runningWorkers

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

    // The session is watched while `body` runs. Its own timer is stopped again before it reads for the first time.
    def watching[A](toPull: Map[HourId, Long], toReplay: Map[HourId, Long])(body: => A): A = {
      reporter.start(session = Session, toPull = toPull, toReplay = toReplay)
      try body
      finally reporter.stop()
    }
  }

  private val everyHour = Map(first -> 10000L, second -> 12000L, third -> 8000L)

  "ProgressReporter" should {
    "print the totals of the pull and the hours in flight at every read" in {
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
            Level.INFO -> "in flight   2026112712 0% · 2026112713 0%"
          ),
          Vector(
            Level.INFO -> ("pulling     0 of 3 hours · 2,000 of 30,000 runs (6%) · 3.5 GB of rows · 107 runs/s · " +
              "119 MB/s · about 4 min left"),
            Level.INFO -> "in flight   2026112712 20% · 2026112713 0%"
          )
        )
      }
    }

    "print a line with a bar for every hour in flight, after the totals, when bars are asked for" in {
      val fixture = new Fixture(Map("progressStyle" -> "bars"))
      fixture.watching(toPull = everyHour, toReplay = everyHour) {
        fixture.running(startedSeconds = 0L, workers = Vector("sync" -> first, "sync" -> second))
        fixture.pulling(hour = first, seconds = 5, runsDone = 0L, bytes = 0L)
        fixture.pulling(hour = second, seconds = 5, runsDone = 0L, bytes = 0L)
        fixture.read(5)
        fixture.pulling(hour = first, seconds = 35, runsDone = 2000L, bytes = 2500000000L)
        fixture.pulling(hour = second, seconds = 35, runsDone = 0L, bytes = 1250000000L)

        fixture.read(35) shouldBe Vector(
          Level.INFO -> ("pulling     0 of 3 hours · 2,000 of 30,000 runs (6%) · 3.5 GB of rows · 107 runs/s · " +
            "119 MB/s · about 4 min left"),
          Level.INFO -> "in flight   2026112712 [####................]  20%",
          Level.INFO -> "in flight   2026112713 [....................]   0%"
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
            Level.INFO -> "in flight   2026112712 0%"
          ),
          Vector(
            Level.INFO -> "hour 2026112712 pulled (1/1) · 10,000 runs · 9.31 GB of rows into 1.86 GB (5.0x) · 3m 18s"
          ),
          Vector(
            Level.INFO -> "replaying   0 of 1 hours · 150 of 10,000 runs (1%) · time left not known",
            Level.INFO -> "in flight   2026112712 1%"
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
          Vector(Level.INFO -> "in flight   2026112712 20%"),
          Vector(Level.INFO -> "in flight   2026112712 20% quiet 30 s"),
          Vector(Level.INFO -> "in flight   2026112712 20% quiet 1m 00s"),
          Vector(Level.INFO -> "in flight   2026112712 20% quiet 1m 30s"),
          Vector(
            Level.WARNING -> ("hour 2026112712 pull STALLED · no new data for 2m 00s at 2,000 of 10,000 runs · " +
              "the worker answers, the warehouse sends nothing · the tool keeps waiting"),
            Level.INFO -> "in flight   2026112712 20% STALLED 2m 00s"
          ),
          Vector(Level.INFO -> "in flight   2026112712 20% STALLED 2m 30s")
        )
        // Only the stalled hour is left, so no time can be given. The speed is that of the last 2 minutes.
        silent.last.head shouldBe Level.INFO ->
          ("pulling     0 of 1 hours · 2,000 of 10,000 runs (20%) · 2.3 GB of rows · 0 runs/s · 0 MB/s · " +
            "time left not known (1 hour stalled)")
        again shouldBe Vector(
          Level.INFO -> "hour 2026112712 pull moves again after 2m 30s without data",
          Level.INFO -> ("pulling     0 of 1 hours · 4,000 of 10,000 runs (40%) · 4.2 GB of rows · 17 runs/s · " +
            "64 MB/s · about 6 min left"),
          Level.INFO -> "in flight   2026112712 40%"
        )
      }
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
        late.last shouldBe Level.INFO -> "in flight   2026112712 20% quiet 1m 00s"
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
        later.last shouldBe Level.INFO -> "in flight   2026112713 0%"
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
          Level.INFO -> "in flight   2026112713 50%"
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

    "print nothing for a session it does not watch" in {
      val fixture = new Fixture(Map.empty)
      fixture.running(startedSeconds = 0L, workers = Vector("sync" -> first))

      fixture.printed {
        fixture.reporter.read(at(5))
        fixture.reporter.pulled(hour = first, manifest = manifest(hour = first, runs = 10000L))
      } shouldBe Vector.empty
    }

    "read on its own timer once it is started, and no more once it is stopped" in {
      val fixture = new Fixture(Map("progressSeconds" -> "1"))

      fixture.reporter.start(session = Session, toPull = Map(first -> 10000L), toReplay = Map.empty)
      try eventually(verify(fixture.workerLauncher, atLeastOnce()).runningWorkers)
      finally fixture.reporter.stop()
      clearInvocations(fixture.workerLauncher)
      Thread.sleep(1500)

      verify(fixture.workerLauncher, never()).runningWorkers
    }
  }
}

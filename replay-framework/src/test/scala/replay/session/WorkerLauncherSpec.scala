package replay.session

import java.nio.file.Files
import java.nio.file.Path
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.Millis
import org.scalatest.time.Seconds
import org.scalatest.time.Span
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.config.ReplayOptions
import replay.coverage.CoverageAgent
import replay.fixture.FixtureAdapter
import replay.model.HourId
import replay.model.UnitProgress
import replay.progress.ProgressReader
import replay.store.DataLayout
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters._

// The launcher starts real worker JVMs, so this spec starts only two: one that ends well and one that is stopped.
// The cases after a stop start none.
// Both run the sync step of a made-up hour of the fixture agent. ReplayCommandSpec covers the replay step.
class WorkerLauncherSpec extends AnyWordSpec with Matchers with Eventually {

  private val Session = "20261128-101500-00ff"
  // What a JVM reports for a process that was killed: 128 plus the number of the kill signal.
  private val Killed = 137

  private val hour = HourId.parse("2026112803").toOption.get

  implicit override val patienceConfig: PatienceConfig =
    PatienceConfig(
      timeout = Span(length = 20, units = Seconds),
      interval = Span(length = 10, units = Millis)
    )

  // A launcher for the fixture agent, with the options a worker JVM is started with.
  private final class Fixture(sourceTimeScale: Int) {
    val options: ReplayOptions = ReplayOptions(
      Map(
        "agent" -> FixtureAdapter.Name,
        "dataRoot" -> Files.createTempDirectory("replay-worker-launcher-spec").toString,
        "mock.runsPerHour" -> "5",
        "mock.payloadKb" -> "1",
        "mock.sourceModel.timeScale" -> sourceTimeScale.toString
      )
    )
    private val settings = TestSettings.load(options.values)
    private val adapter = mock(classOf[ReplayAdapter])
    doReturn(FixtureAdapter.Name).when(adapter).name

    val layout = new DataLayout(replaySettings = settings, replayAdapter = adapter)
    val coverageAgent = mock(classOf[CoverageAgent])
    val launcher = new WorkerLauncher(replaySettings = settings, dataLayout = layout, coverageAgent = coverageAgent)

    def unit: Path = layout.unitDirectory(session = Session, hour = hour)

    def run(step: String): Either[String, Unit] =
      launcher.run(step = step, hour = hour, session = Session, replayOptions = options)
  }

  "WorkerLauncher" should {
    "run a step of an hour in a JVM of its own, without coverage for a sync, and keep its output in a log" in {
      val fixture = new Fixture(sourceTimeScale = 0)

      fixture.run(Scheduler.SyncStep) shouldBe Right(())

      Vector(
        fixture.layout.packDirectory(hour).resolve(DataLayout.ManifestFile),
        fixture.unit.resolve("sync.log")
      ).map(Files.isRegularFile(_)) shouldBe Vector(true, true)
      verifyNoInteractions(fixture.coverageAgent)
      fixture.launcher.runningPids shouldBe Vector.empty
      fixture.launcher.runningWorkers shouldBe Vector.empty
    }

    "know the worker that runs, stop it on request, and say how it ended and where its log is" in {
      // With a time scale of 1 the stand-in warehouse takes as long as the real one: seconds for one query.
      val fixture = new Fixture(sourceTimeScale = 1)
      val before = System.currentTimeMillis()

      val ended = Future(fixture.run(Scheduler.SyncStep))(ExecutionContext.global)
      val pids = eventually {
        val running = fixture.launcher.runningPids
        running.size shouldBe 1
        running
      }
      val workers = fixture.launcher.runningWorkers
      // The worker JVM reports its progress next to its log, under its own process id.
      val reported = eventually {
        val progress = new ProgressReader(fixture.layout)
          .read(session = Session, hour = hour, step = Scheduler.SyncStep, pid = pids.head)
        progress.map(_.phase) shouldBe Some(UnitProgress.Pulling)
        progress
      }
      val children = ProcessHandle.current().children().iterator().asScala.map(_.pid()).toVector
      fixture.launcher.stopAll()
      // The stop returns when the worker has ended: what the worker left behind can be removed right after it.
      val aliveAfterStop = ProcessHandle.of(pids.head).map[Boolean](_.isAlive).orElse(false)

      workers.map(_.copy(startedAtMs = 0L)) shouldBe
        Vector(RunningWorker(step = "sync", hour = hour, session = Session, pid = pids.head, startedAtMs = 0L))
      workers.map(_.startedAtMs >= before) shouldBe Vector(true)
      reported.map(progress => (progress.step, progress.hour, progress.pid, progress.runsDone)) shouldBe
        Some(("sync", "2026112803", pids.head, 0L))

      Await.result(awaitable = ended, atMost = 20.seconds) shouldBe
        Left(s"the sync worker exited with code $Killed, see ${fixture.unit.resolve("sync.log")}")
      children should contain(pids.head)
      aliveAfterStop shouldBe false
      fixture.launcher.runningPids shouldBe Vector.empty
    }

    "start no worker after it was told to stop, so an hour that still waited cannot run on behind an interrupt" in {
      val fixture = new Fixture(sourceTimeScale = 0)
      doReturn(Vector.empty[String])
        .when(fixture.coverageAgent)
        .jvmArguments(fixture.unit.resolve(DataLayout.CoverageFile))
      fixture.launcher.stopAll()

      Vector(Scheduler.SyncStep, Scheduler.ReplayStep).map(fixture.run) shouldBe Vector(
        Left("the sync worker was not started: the session is stopped"),
        Left("the replay worker was not started: the session is stopped")
      )

      fixture.launcher.runningPids shouldBe Vector.empty
      Files.exists(fixture.unit.resolve("sync.log")) shouldBe false
      Files.exists(fixture.layout.packDirectory(hour)) shouldBe false
    }

    "ask the coverage agent for the JVM arguments of a replay worker, and say when a worker cannot start" in {
      val fixture = new Fixture(sourceTimeScale = 0)
      doThrow(new IllegalStateException("no agent jar"))
        .when(fixture.coverageAgent)
        .jvmArguments(fixture.unit.resolve(DataLayout.CoverageFile))

      fixture.run(Scheduler.ReplayStep) shouldBe
        Left("the replay worker could not start: java.lang.IllegalStateException: no agent jar")
    }
  }
}

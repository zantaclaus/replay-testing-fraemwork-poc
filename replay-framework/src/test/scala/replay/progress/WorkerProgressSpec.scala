package replay.progress

import io.circe.jawn.decode
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.Millis
import org.scalatest.time.Seconds
import org.scalatest.time.Span
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.model.HourId
import replay.model.UnitProgress
import scala.jdk.CollectionConverters._
import scala.util.Using

class WorkerProgressSpec extends AnyWordSpec with Matchers with Eventually {

  private val AnHour = 3600000L
  private val hour = HourId(date = LocalDate.of(2026, 11, 27), hour = 16)
  private val ownPid = ProcessHandle.current().pid()

  implicit override val patienceConfig: PatienceConfig =
    PatienceConfig(
      timeout = Span(length = 20, units = Seconds),
      interval = Span(length = 10, units = Millis)
    )

  private def workerProgress(intervalMs: Long): WorkerProgress =
    new WorkerProgress(TestSettings.load(Map("progress.workerIntervalMs" -> intervalMs.toString)))

  // The progress file of a worker, in a folder of the hour that is not there yet.
  private def progressFile(): Path =
    Files.createTempDirectory("replay-worker-progress-spec").resolve("units").resolve(hour.key)
      .resolve("sync-progress.json")

  private def read(file: Path): Option[UnitProgress] =
    Some(file).filter(Files.isRegularFile(_)).flatMap(found => decode[UnitProgress](Files.readString(found)).toOption)

  // What the file holds, without the time it was written at.
  private def counts(file: Path): Option[UnitProgress] = read(file).map(_.copy(at = 0L))

  private def reported(phase: String, runsTotal: Long, runsDone: Long, bytesDone: Long, rows: Long, bytes: Long) =
    Some(
      UnitProgress(
        step = "sync",
        hour = "2026112716",
        pid = ownPid,
        at = 0L,
        phase = phase,
        runsTotal = runsTotal,
        runsDone = runsDone,
        bytesDone = bytesDone,
        rows = rows,
        bytes = bytes
      )
    )

  "WorkerProgress" should {
    "write that its step is starting as soon as it starts, into a folder it makes itself" in {
      val file = progressFile()
      val before = System.currentTimeMillis()

      workerProgress(intervalMs = AnHour).start(file = file, step = "sync", hour = hour)

      eventually {
        counts(file) shouldBe
          reported(phase = "starting", runsTotal = 0L, runsDone = 0L, bytesDone = 0L, rows = 0L, bytes = 0L)
      }
      read(file).map(_.at >= before) shouldBe Some(true)
    }

    "write a step to the next phase at once, with everything it has counted" in {
      val file = progressFile()
      val progress = workerProgress(intervalMs = AnHour)
      progress.start(file = file, step = "sync", hour = hour)
      eventually(counts(file).map(_.phase) shouldBe Some("starting"))

      // Three rows of two runs arrive, and then their batch is written to the pack.
      (1 to 3).foreach(_ => progress.rowReceived())
      Vector(1000L, 300L, 700L).foreach(progress.bytesReceived)
      progress.runsWritten(2L)
      // The first row of the next batch is received, and not in the pack yet.
      progress.rowReceived()
      progress.bytesReceived(500L)
      progress.enter(UnitProgress.Pulling)

      counts(file) shouldBe
        reported(phase = "pulling", runsTotal = 0L, runsDone = 2L, bytesDone = 2000L, rows = 4L, bytes = 2500L)
    }

    "report the runs that a replay will go through, and every run that it replayed" in {
      val file = progressFile()
      val progress = workerProgress(intervalMs = AnHour)
      progress.start(file = file, step = "sync", hour = hour)

      progress.expectRuns(500L)
      (1 to 3).foreach(_ => progress.runReplayed())
      progress.enter(UnitProgress.Replaying)

      counts(file) shouldBe
        reported(phase = "replaying", runsTotal = 500L, runsDone = 3L, bytesDone = 0L, rows = 0L, bytes = 0L)
    }

    "write the file again at every interval, also when nothing changed, so that a fresh file means a live worker" in {
      val file = progressFile()

      // It cannot be stopped: it lives as long as its worker JVM. This one ticks until the specs end.
      workerProgress(intervalMs = 50).start(file = file, step = "sync", hour = hour)

      val first = eventually(read(file).get)
      val later = eventually {
        val now = read(file).get
        now.at should be > first.at
        now
      }
      later.copy(at = 0L) shouldBe first.copy(at = 0L)
    }

    "replace the file in one step, and leave nothing else in the folder" in {
      val file = progressFile()
      val progress = workerProgress(intervalMs = AnHour)
      progress.start(file = file, step = "sync", hour = hour)
      eventually(counts(file).map(_.phase) shouldBe Some("starting"))

      progress.enter(UnitProgress.Finishing)

      Using.resource(Files.list(file.getParent))(_.iterator().asScala.toVector) shouldBe Vector(file)
    }

    "count without a file when it was never started" in {
      val progress = workerProgress(intervalMs = AnHour)

      // replayRun pulls and replays in its own JVM, and no scheduler reads its progress.
      progress.rowReceived()
      progress.runsWritten(1L)
      progress.enter(UnitProgress.Finishing)

      succeed
    }

    "go on when the file cannot be written" in {
      // The folder of the file is a file itself, so nothing can be written into it.
      val blocked = Files.createTempFile("replay-worker-progress-spec", ".blocked")
      val progress = workerProgress(intervalMs = AnHour)

      progress.start(file = blocked.resolve("sync-progress.json"), step = "sync", hour = hour)
      progress.enter(UnitProgress.Pulling)

      Files.isRegularFile(blocked) shouldBe true
    }
  }
}

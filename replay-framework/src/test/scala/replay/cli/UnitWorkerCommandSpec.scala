package replay.cli

import cats.data.EitherT
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AsyncWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.config.ReplayOptions
import replay.model.HourId
import replay.model.ReplayError
import replay.model.UnitSummary
import replay.precheck.Prechecks
import replay.progress.WorkerProgress
import replay.replayer.HourReplay
import replay.session.WorkerHeapSampler
import replay.store.DataLayout
import replay.store.PackManifest
import replay.store.PackWriter
import replay.sync.HourSync
import scala.concurrent.Future

class UnitWorkerCommandSpec extends AsyncWordSpec with Matchers {

  private val hour = HourId(date = LocalDate.of(2026, 11, 27), hour = 22)
  private val session = "20261128-091500-a3f1"
  private val syncStep = Map("step" -> "sync", "session" -> session, "hour" -> hour.key)
  private val replayStep = syncStep + ("step" -> "replay")

  private val manifest = PackManifest(
    schemaVersion = PackManifest.SchemaVersion,
    agent = "agent-a",
    hour = hour.key,
    runs = 2,
    rawBytes = 4096,
    packBytes = 1024,
    queries = 1,
    syncMs = 40,
    createdAt = "2026-11-28T09:15:01Z"
  )
  private val summary = UnitSummary(
    hour = hour.key,
    done = true,
    failure = None,
    runs = 2,
    verdicts = Map("match" -> 2L),
    groups = Vector.empty,
    ruleHits = Map.empty,
    proposedRuleHits = Map.empty,
    replayMs = 30,
    slowestRunMicros = 900,
    peakHeapMb = 64
  )

  // A worker with these options, in a JVM that runs in the production zone.
  private final class Fixture(options: Map[String, String]) {
    private val settings = TestSettings.load(
      Map(
        "dataRoot" -> Files.createTempDirectory("replay-unit-worker-spec").toString,
        "reportRoot" -> Files.createTempDirectory("replay-unit-worker-spec-reports").toString
      )
    )
    private val adapter = mock(classOf[ReplayAdapter])
    doReturn("agent-a").when(adapter).name
    val layout = new DataLayout(replaySettings = settings, replayAdapter = adapter)
    val pack: Path = layout.packDirectory(hour)
    val unit: Path = layout.unitDirectory(session = session, hour = hour)
    val prechecks: Prechecks = mock(classOf[Prechecks])
    val hourSync: HourSync = mock(classOf[HourSync])
    val hourReplay: HourReplay = mock(classOf[HourReplay])
    val workerHeapSampler: WorkerHeapSampler = mock(classOf[WorkerHeapSampler])
    val workerProgress: WorkerProgress = mock(classOf[WorkerProgress])
    doReturn(Right(())).when(prechecks).timeZone()
    val command = new UnitWorkerCommand(
      replayOptions = ReplayOptions(options),
      dataLayout = layout,
      prechecks = prechecks,
      hourSync = hourSync,
      hourReplay = hourReplay,
      packWriter = mock(classOf[PackWriter]),
      workerHeapSampler = workerHeapSampler,
      workerProgress = workerProgress
    )
  }

  "UnitWorkerCommand" should {
    "pull the whole hour into the store for the sync step, and sample its heap and report its progress next to its log" in {
      val fixture = new Fixture(syncStep)
      doReturn(EitherT.rightT[Future, ReplayError](manifest)).when(fixture.hourSync).wholeHour(
        hour = hour,
        session = session,
        target = fixture.pack
      )

      fixture.command.run().value.map { ended =>
        verify(fixture.workerHeapSampler).start(fixture.unit.resolve("sync-heap.csv"))
        verify(fixture.workerProgress).start(
          file = fixture.unit.resolve("sync-progress.json"),
          step = "sync",
          hour = hour
        )
        verifyNoInteractions(fixture.hourReplay)
        ended shouldBe Right(())
      }
    }

    "replay every run of the hour's pack for the replay step" in {
      val fixture = new Fixture(replayStep)
      doReturn(Right(summary)).when(fixture.hourReplay).run(
        hour = hour,
        pack = fixture.pack,
        output = fixture.unit,
        wanted = None
      )

      fixture.command.run().value.map { ended =>
        verify(fixture.workerHeapSampler).start(fixture.unit.resolve("replay-heap.csv"))
        verify(fixture.workerProgress).start(
          file = fixture.unit.resolve("replay-progress.json"),
          step = "replay",
          hour = hour
        )
        verifyNoInteractions(fixture.hourSync)
        ended shouldBe Right(())
      }
    }

    "replay only the runs that the session listed for the hour" in {
      val fixture = new Fixture(replayStep)
      Files.createDirectories(fixture.unit)
      Files.writeString(fixture.unit.resolve("wanted-runs.txt"), "r-2026112722-000003\nr-2026112722-000017\n")
      doReturn(Right(summary)).when(fixture.hourReplay).run(
        hour = hour,
        pack = fixture.pack,
        output = fixture.unit,
        wanted = Some(Set("r-2026112722-000003", "r-2026112722-000017"))
      )

      fixture.command.run().value.map(_ shouldBe Right(()))
    }

    "hand back what went wrong in its step" in {
      val syncing = new Fixture(syncStep)
      val replaying = new Fixture(replayStep)
      doReturn(EitherT.leftT[Future, PackManifest](ReplayError.Io("cannot open the pack: made-up disk problem")))
        .when(syncing.hourSync)
        .wholeHour(hour = hour, session = session, target = syncing.pack)
      doReturn(Left(ReplayError.Io("bad pack 22: no readable manifest (made-up)"))).when(replaying.hourReplay).run(
        hour = hour,
        pack = replaying.pack,
        output = replaying.unit,
        wanted = None
      )

      Future.traverse(Vector(syncing, replaying))(_.command.run().value).map {
        _ shouldBe Vector(
          Left(ReplayError.Io("cannot open the pack: made-up disk problem")),
          Left(ReplayError.Io("bad pack 22: no readable manifest (made-up)"))
        )
      }
    }

    "refuse a step it does not know" in {
      val fixture = new Fixture(syncStep + ("step" -> "paint"))

      fixture.command.run().value.map { ended =>
        verifyNoInteractions(fixture.hourSync, fixture.hourReplay)
        ended shouldBe Left(ReplayError.Setup("unknown step 'paint'"))
      }
    }

    "refuse to start without its step, its session or its hour" in {
      Future.traverse(Vector("step", "session", "hour")) { missing =>
        new Fixture(syncStep - missing).command.run().value
      }.map {
        _ shouldBe Vector(
          Left(ReplayError.Setup("missing option -Preplay.step=...")),
          Left(ReplayError.Setup("missing option -Preplay.session=...")),
          Left(ReplayError.Setup("missing option -Preplay.hour=..."))
        )
      }
    }

    "refuse an hour that it cannot read" in {
      new Fixture(syncStep + ("hour" -> "2026112725")).command.run().value.map {
        _ shouldBe Left(ReplayError.Setup("'2026112725' is not an hour (expected yyyyMMddHH)"))
      }
    }

    "do nothing in a JVM that runs outside the production zone" in {
      val fixture = new Fixture(syncStep)
      val wrongZone = ReplayError.Setup("this JVM runs in zone Asia/Tokyo, the production zone is UTC (made-up)")
      doReturn(Left(wrongZone)).when(fixture.prechecks).timeZone()

      fixture.command.run().value.map { ended =>
        verifyNoInteractions(fixture.workerHeapSampler, fixture.hourSync, fixture.hourReplay)
        ended shouldBe Left(wrongZone)
      }
    }
  }
}

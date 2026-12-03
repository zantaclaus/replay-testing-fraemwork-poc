package replay.session

import io.circe.jawn.decode
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.same
import org.mockito.Mockito
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.stubbing.Answer
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.config.ReplayOptions
import replay.model.HourId
import replay.model.ReplayError
import replay.model.UnitSummary
import replay.report.HourOutcome
import replay.store.DataLayout
import replay.store.Janitor
import replay.store.PackManifest
import replay.store.PackReader
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.concurrent.duration.DurationInt

class SchedulerSpec extends AnyWordSpec with Matchers with Eventually {

  private val Session = "20261128-101500-00ff"
  private val Limit = 2
  private val OutOfMemory = "the replay worker ran out of memory (heap 1024 MB)"

  private val options = ReplayOptions(Map("agent" -> "agent-a"))
  private val first = HourId.parse("2026112810").toOption.get
  private val second = first.next
  private val third = second.next
  private val fourth = third.next

  // A scheduler that may run two syncs and two replays at once, with every collaborator a mock.
  private final class Fixture(retain: String) {
    private val settings = TestSettings.load(
      Map(
        "dataRoot" -> Files.createTempDirectory("replay-scheduler-spec").toString,
        "warehouseQueries" -> Limit.toString,
        "workers" -> Limit.toString,
        "retain" -> retain
      )
    )
    private val adapter = mock(classOf[ReplayAdapter])
    doReturn("agent-a").when(adapter).name

    val layout = new DataLayout(replaySettings = settings, replayAdapter = adapter)
    val workerLauncher = mock(classOf[WorkerLauncher])
    val packReader = mock(classOf[PackReader])
    val janitor = mock(classOf[Janitor])
    val resultsReader = mock(classOf[ResultsReader])
    val progressReporter = mock(classOf[ProgressReporter])
    val scheduler = new Scheduler(
      replaySettings = settings,
      dataLayout = layout,
      workerLauncher = workerLauncher,
      packReader = packReader,
      janitor = janitor,
      resultsReader = resultsReader,
      progressReporter = progressReporter
    )

    def pack(hour: HourId): Path = layout.packDirectory(hour)

    // The folder of a pack is worked out first: the layout asks a mock for the name of the agent, and Mockito
    // refuses a call to a mock while another one is being stubbed.
    def inStore(hour: HourId): Unit = {
      val folder = pack(hour)
      doReturn(true).when(packReader).exists(folder)
      // An hour that was in the store has no sync log in the session.
      doReturn(true).when(resultsReader).fromStore(session = Session, hour = hour)
      ()
    }

    def manifestIs(hour: HourId, manifest: Either[ReplayError, PackManifest]): Unit = {
      val folder = pack(hour)
      doReturn(manifest).when(packReader).manifest(folder)
      ()
    }

    def workerEnds(step: String, hour: HourId, outcome: Either[String, Unit]): Unit = {
      doReturn(outcome).when(workerLauncher).run(step = step, hour = hour, session = Session, replayOptions = options)
      ()
    }

    // What unit.json of the hour holds before the replay worker runs, and what it holds afterwards.
    def summaryIs(hour: HourId, before: Option[UnitSummary], afterwards: Option[UnitSummary]): Unit = {
      doReturn(before, afterwards).when(resultsReader).summary(session = Session, hour = hour)
      ()
    }

    def verifyNoWorker(step: String, hour: HourId): Unit = {
      verify(workerLauncher, never()).run(step = step, hour = hour, session = Session, replayOptions = options)
      ()
    }
  }

  // A worker that only ends when `Limit` workers run at the same moment, and that counts how many do.
  private final class Crowd {
    private val running = new AtomicInteger(0)
    private val together = new CyclicBarrier(Limit)
    val peak = new AtomicInteger(0)

    val worker: Answer[Either[String, Unit]] = _ => {
      peak.accumulateAndGet(running.incrementAndGet(), (seen: Int, now: Int) => math.max(seen, now))
      together.await(10, TimeUnit.SECONDS)
      running.decrementAndGet()
      Right(())
    }
  }

  private def manifest(hour: HourId, runs: Long): PackManifest = PackManifest(
    schemaVersion = PackManifest.SchemaVersion,
    agent = "agent-a",
    hour = hour.key,
    runs = runs,
    rawBytes = 5000000,
    packBytes = 800000,
    queries = 2,
    syncMs = 4000,
    createdAt = "2026-11-28T11:05:00Z"
  )

  private def summary(hour: HourId, done: Boolean): UnitSummary = UnitSummary(
    hour = hour.key,
    done = done,
    failure = None,
    runs = 80,
    verdicts = Map("match" -> 80L),
    groups = Vector.empty,
    ruleHits = Map.empty,
    proposedRuleHits = Map.empty,
    replayMs = 3000,
    slowestRunMicros = 900,
    peakHeapMb = 300
  )

  private val Shares = "expected difference 0.00% · mismatch 0.00%"

  "Scheduler" should {
    "pull the hours that are not in the store, and say what the store has of every hour" in {
      val fixture = new Fixture(retain = "window")
      val syncFailed = "the sync worker exited with code 1, see sync.log"
      fixture.inStore(first)
      fixture.manifestIs(hour = first, manifest = Right(manifest(hour = first, runs = 80)))
      fixture.workerEnds(step = Scheduler.SyncStep, hour = second, outcome = Right(()))
      fixture.manifestIs(hour = second, manifest = Right(manifest(hour = second, runs = 90)))
      fixture.workerEnds(step = Scheduler.SyncStep, hour = third, outcome = Left(syncFailed))
      fixture.workerEnds(step = Scheduler.SyncStep, hour = fourth, outcome = Right(()))
      fixture.manifestIs(hour = fourth, manifest = Left(ReplayError.Io("bad pack 13: schema version 9")))

      fixture.scheduler.syncOnly(
        session = Session,
        window = Vector(first.previous, first, second, third, fourth),
        hours = Vector(first, second, third, fourth),
        expectedRuns = Map(second -> 90L, third -> 100L),
        replayOptions = options
      ) shouldBe Vector(
        first -> Right(manifest(hour = first, runs = 80)),
        second -> Right(manifest(hour = second, runs = 90)),
        third -> Left(syncFailed),
        fourth -> Left("bad pack 13: schema version 9")
      )
      fixture.verifyNoWorker(step = Scheduler.SyncStep, hour = first)
      Vector(first, second, third, fourth).foreach(hour =>
        fixture.verifyNoWorker(step = Scheduler.ReplayStep, hour = hour)
      )
    }

    "tell the reporter the whole window and which hours it pulls, how each pull ended, and print a failed pull" in {
      val fixture = new Fixture(retain = "window")
      val syncFailed = "the sync worker exited with code 1, see sync.log"
      fixture.inStore(first)
      fixture.manifestIs(hour = first, manifest = Right(manifest(hour = first, runs = 80)))
      fixture.workerEnds(step = Scheduler.SyncStep, hour = second, outcome = Right(()))
      fixture.manifestIs(hour = second, manifest = Right(manifest(hour = second, runs = 90)))
      fixture.workerEnds(step = Scheduler.SyncStep, hour = third, outcome = Left(syncFailed))
      fixture.workerEnds(step = Scheduler.SyncStep, hour = fourth, outcome = Right(()))
      fixture.manifestIs(hour = fourth, manifest = Left(ReplayError.Io("bad pack 13: schema version 9")))

      fixture.scheduler.syncOnly(
        session = Session,
        window = Vector(first.previous, first, second, third, fourth),
        hours = Vector(first, second, third, fourth),
        expectedRuns = Map(second -> 90L, third -> 100L),
        replayOptions = options
      )

      // The window also has an hour that the command does not pull. The hour that is in the store is not pulled
      // either, and an hour that the pre-check did not count has 0 runs.
      val reported = Mockito.inOrder(fixture.progressReporter)
      reported.verify(fixture.progressReporter).start(
        session = Session,
        window = Vector(first.previous, first, second, third, fourth),
        toPull = Map(second -> 90L, third -> 100L, fourth -> 0L),
        toReplay = Map.empty
      )
      reported.verify(fixture.progressReporter).stop()
      verify(fixture.progressReporter).pulled(hour = second, manifest = manifest(hour = second, runs = 90))
      verify(fixture.progressReporter).pullFailed(third)
      verify(fixture.progressReporter).pullFailed(fourth)
      verify(fixture.progressReporter).line(s"hour 2026112812 FAILED: $syncFailed")
      verify(fixture.progressReporter).line("hour 2026112813 FAILED: bad pack 13: schema version 9")
      verify(fixture.progressReporter, never()).pulled(hour = same(first), manifest = any(classOf[PackManifest]))
    }

    "never run more syncs at once than the warehouse allows" in {
      val fixture = new Fixture(retain = "window")
      val crowd = new Crowd
      doAnswer(crowd.worker).when(fixture.workerLauncher).run(
        step = anyString(),
        hour = any(classOf[HourId]),
        session = anyString(),
        replayOptions = any(classOf[ReplayOptions])
      )
      doReturn(Left(ReplayError.Io("no pack"))).when(fixture.packReader).manifest(any(classOf[Path]))

      fixture.scheduler.syncOnly(
        session = Session,
        window = Vector(first.previous, first, second, third, fourth),
        hours = Vector(first, second, third, fourth),
        expectedRuns = Map.empty,
        replayOptions = options
      ).map(_._1) shouldBe Vector(first, second, third, fourth)
      crowd.peak.get() shouldBe Limit
    }

    "sync an hour that is not in the store, then replay it" in {
      val fixture = new Fixture(retain = "window")
      fixture.workerEnds(step = Scheduler.SyncStep, hour = first, outcome = Right(()))
      fixture.manifestIs(hour = first, manifest = Right(manifest(hour = first, runs = 80)))
      fixture.workerEnds(step = Scheduler.ReplayStep, hour = first, outcome = Right(()))
      fixture.summaryIs(hour = first, before = None, afterwards = Some(summary(hour = first, done = true)))

      fixture.scheduler.run(
        session = Session,
        hours = Vector(first),
        expectedRuns = Map(first -> 80L),
        replayOptions = options
      ) shouldBe Vector(
        HourOutcome(
          hour = first,
          summary = summary(hour = first, done = true),
          manifest = Some(manifest(hour = first, runs = 80)),
          fromStore = false
        )
      )
      val steps = Mockito.inOrder(fixture.workerLauncher)
      Vector(Scheduler.SyncStep, Scheduler.ReplayStep).foreach { step =>
        steps.verify(fixture.workerLauncher).run(step = step, hour = first, session = Session, replayOptions = options)
      }
      val used = fixture.pack(first)
      verify(fixture.janitor).markUsed(used)
    }

    "tell the reporter what it pulls and replays, how each step ended, and print the line of the hour" in {
      val fixture = new Fixture(retain = "window")
      fixture.workerEnds(step = Scheduler.SyncStep, hour = first, outcome = Right(()))
      fixture.manifestIs(hour = first, manifest = Right(manifest(hour = first, runs = 80)))
      fixture.workerEnds(step = Scheduler.ReplayStep, hour = first, outcome = Right(()))
      fixture.summaryIs(hour = first, before = None, afterwards = Some(summary(hour = first, done = true)))

      fixture.scheduler.run(
        session = Session,
        hours = Vector(first),
        expectedRuns = Map(first -> 75L),
        replayOptions = options
      )

      val reported = Mockito.inOrder(fixture.progressReporter)
      reported.verify(fixture.progressReporter).start(
        session = Session,
        window = Vector(first),
        toPull = Map(first -> 75L),
        toReplay = Map(first -> 75L)
      )
      reported.verify(fixture.progressReporter).pulled(hour = first, manifest = manifest(hour = first, runs = 80))
      reported.verify(fixture.progressReporter).replayed(hour = first, runs = 80L, replayMs = 3000L)
      reported.verify(fixture.progressReporter).line(
        s"hour 2026112810 done (1/1) · 80 runs · match 100.00% · $Shares · couldn't replay 0.00%"
      )
      reported.verify(fixture.progressReporter).stop()
    }

    "expect of a replay the runs of the pack, or the runs that the session listed for the hour" in {
      val fixture = new Fixture(retain = "window")
      Vector(first, second).foreach { hour =>
        fixture.inStore(hour)
        fixture.manifestIs(hour = hour, manifest = Right(manifest(hour = hour, runs = 80)))
        fixture.workerEnds(step = Scheduler.ReplayStep, hour = hour, outcome = Right(()))
        fixture.summaryIs(hour = hour, before = None, afterwards = Some(summary(hour = hour, done = true)))
      }
      val listed = fixture.layout.unitDirectory(session = Session, hour = second)
      Files.createDirectories(listed)
      Files.writeString(listed.resolve(DataLayout.WantedFile), "r-2026112811-000003\nr-2026112811-000017\n")

      fixture.scheduler.run(
        session = Session,
        hours = Vector(first, second),
        expectedRuns = Map.empty,
        replayOptions = options
      )

      verify(fixture.progressReporter).start(
        session = Session,
        window = Vector(first, second),
        toPull = Map.empty,
        toReplay = Map(first -> 80L, second -> 2L)
      )
    }

    "print the line of an hour when the hour ends, also while every replay worker is busy" in {
      val fixture = new Fixture(retain = "window")
      val syncFailed = "the sync worker exited with code 12, see sync.log"
      val release = new CountDownLatch(1)
      val busy: Answer[Either[String, Unit]] = _ => {
        release.await(10, TimeUnit.SECONDS)
        Right(())
      }
      Vector(first, second).foreach { hour =>
        fixture.inStore(hour)
        fixture.manifestIs(hour = hour, manifest = Right(manifest(hour = hour, runs = 80)))
        doAnswer(busy).when(fixture.workerLauncher).run(
          step = Scheduler.ReplayStep,
          hour = hour,
          session = Session,
          replayOptions = options
        )
        fixture.summaryIs(hour = hour, before = None, afterwards = Some(summary(hour = hour, done = true)))
      }
      fixture.workerEnds(step = Scheduler.SyncStep, hour = third, outcome = Left(syncFailed))
      fixture.summaryIs(hour = third, before = None, afterwards = None)

      val running = Future(
        fixture.scheduler.run(
          session = Session,
          hours = Vector(first, second, third),
          expectedRuns = Map(third -> 50L),
          replayOptions = options
        )
      )(ExecutionContext.global)

      // Both replay workers are still busy here. Only afterwards may they end.
      // Each look is short: a Mockito timeout would hold the lock of the reporter, and the scheduler would wait for it.
      try eventually(timeout(5.seconds), interval(20.millis)) {
          verify(fixture.progressReporter).line(
            text =
              s"hour 2026112812 done (1/3) · 50 runs · match 0.00% · $Shares · couldn't replay 100.00% · FAILED: $syncFailed",
            onPanel = s"hour 2026112812 FAILED: $syncFailed"
          )
        }
      finally release.countDown()
      Await.result(running, 20.seconds).map(_.hour) shouldBe Vector(first, second, third)
    }

    "replay an hour that is in the store without a sync" in {
      val fixture = new Fixture(retain = "window")
      fixture.inStore(first)
      fixture.manifestIs(hour = first, manifest = Right(manifest(hour = first, runs = 80)))
      fixture.workerEnds(step = Scheduler.ReplayStep, hour = first, outcome = Right(()))
      fixture.summaryIs(hour = first, before = None, afterwards = Some(summary(hour = first, done = true)))

      fixture.scheduler.run(
        session = Session,
        hours = Vector(first),
        expectedRuns = Map.empty,
        replayOptions = options
      ) shouldBe Vector(
        HourOutcome(
          hour = first,
          summary = summary(hour = first, done = true),
          manifest = Some(manifest(hour = first, runs = 80)),
          fromStore = true
        )
      )
      fixture.verifyNoWorker(step = Scheduler.SyncStep, hour = first)
    }

    "replay again only the hours that a resumed session has not finished" in {
      val fixture = new Fixture(retain = "window")
      Vector(first, second).foreach { hour =>
        fixture.inStore(hour)
        fixture.manifestIs(hour = hour, manifest = Right(manifest(hour = hour, runs = 80)))
      }
      fixture.summaryIs(
        hour = first,
        before = Some(summary(hour = first, done = true)),
        afterwards = Some(summary(hour = first, done = true))
      )
      fixture.workerEnds(step = Scheduler.ReplayStep, hour = second, outcome = Right(()))
      fixture.summaryIs(
        hour = second,
        before = Some(summary(hour = second, done = false)),
        afterwards = Some(summary(hour = second, done = true))
      )

      fixture.scheduler.run(
        session = Session,
        hours = Vector(first, second),
        expectedRuns = Map.empty,
        replayOptions = options
      ) shouldBe Vector(first, second).map { hour =>
        HourOutcome(
          hour = hour,
          summary = summary(hour = hour, done = true),
          manifest = Some(manifest(hour = hour, runs = 80)),
          fromStore = true
        )
      }
      fixture.verifyNoWorker(step = Scheduler.ReplayStep, hour = first)
      // The finished hour counts as replayed from the start, with no time of a worker of this session.
      val reported = Mockito.inOrder(fixture.progressReporter)
      reported.verify(fixture.progressReporter).start(
        session = Session,
        window = Vector(first, second),
        toPull = Map.empty,
        toReplay = Map(first -> 80L, second -> 80L)
      )
      reported.verify(fixture.progressReporter).replayed(hour = first, runs = 80L, replayMs = 0L)
      reported.verify(fixture.progressReporter).replayed(hour = second, runs = 80L, replayMs = 3000L)
    }

    "count every expected run of an hour as failed when its sync fails, and not replay it" in {
      val fixture = new Fixture(retain = "window")
      val syncFailed = "the sync worker exited with code 12, see sync.log"
      fixture.workerEnds(step = Scheduler.SyncStep, hour = first, outcome = Left(syncFailed))
      fixture.summaryIs(hour = first, before = None, afterwards = None)

      fixture.scheduler.run(
        session = Session,
        hours = Vector(first),
        expectedRuns = Map(first -> 120L),
        replayOptions = options
      ) shouldBe Vector(
        HourOutcome(
          hour = first,
          summary = UnitSummary.failed(hour = first, reason = syncFailed, expectedRuns = 120),
          manifest = None,
          fromStore = false
        )
      )
      fixture.verifyNoWorker(step = Scheduler.ReplayStep, hour = first)
      verifyNoInteractions(fixture.janitor)
      verify(fixture.progressReporter).pullFailed(first)
      verify(fixture.progressReporter).replayFailed(first)
    }

    "fail only the hour whose replay worker fails, with the runs of its pack" in {
      val fixture = new Fixture(retain = "window")
      Vector(first, second).foreach { hour =>
        fixture.inStore(hour)
        fixture.manifestIs(hour = hour, manifest = Right(manifest(hour = hour, runs = 80)))
      }
      fixture.workerEnds(step = Scheduler.ReplayStep, hour = first, outcome = Left(OutOfMemory))
      fixture.summaryIs(hour = first, before = None, afterwards = None)
      fixture.workerEnds(step = Scheduler.ReplayStep, hour = second, outcome = Right(()))
      fixture.summaryIs(hour = second, before = None, afterwards = Some(summary(hour = second, done = true)))

      fixture.scheduler.run(
        session = Session,
        hours = Vector(first, second),
        expectedRuns = Map.empty,
        replayOptions = options
      ) shouldBe Vector(
        HourOutcome(
          hour = first,
          summary = UnitSummary.failed(hour = first, reason = OutOfMemory, expectedRuns = 80),
          manifest = Some(manifest(hour = first, runs = 80)),
          fromStore = true
        ),
        HourOutcome(
          hour = second,
          summary = summary(hour = second, done = true),
          manifest = Some(manifest(hour = second, runs = 80)),
          fromStore = true
        )
      )
      verify(fixture.progressReporter).replayFailed(first)
      verify(fixture.progressReporter).replayed(hour = second, runs = 80L, replayMs = 3000L)
    }

    "leave the summary of a failed hour on disk, so that the reports can be written again with the hour in them" in {
      val fixture = new Fixture(retain = "window")
      val reason = "the sync worker exited with code 1, see sync.log"
      fixture.workerEnds(step = Scheduler.SyncStep, hour = first, outcome = Left(reason))
      fixture.summaryIs(hour = first, before = None, afterwards = None)

      fixture.scheduler.run(
        session = Session,
        hours = Vector(first),
        expectedRuns = Map(first -> 120L),
        replayOptions = options
      )

      val written = fixture.layout.unitDirectory(session = Session, hour = first).resolve(DataLayout.UnitFile)
      decode[UnitSummary](Files.readString(written)) shouldBe
        Right(UnitSummary.failed(hour = first, reason = reason, expectedRuns = 120))
    }

    "fail an hour whose replay worker left no summary, with the expected runs when the pack cannot say" in {
      val fixture = new Fixture(retain = "window")
      fixture.workerEnds(step = Scheduler.SyncStep, hour = first, outcome = Right(()))
      fixture.manifestIs(hour = first, manifest = Left(ReplayError.Io("bad pack 10: schema version 9")))
      fixture.workerEnds(step = Scheduler.ReplayStep, hour = first, outcome = Right(()))
      fixture.summaryIs(hour = first, before = None, afterwards = None)

      fixture.scheduler.run(
        session = Session,
        hours = Vector(first),
        expectedRuns = Map(first -> 120L),
        replayOptions = options
      ) shouldBe Vector(
        HourOutcome(
          hour = first,
          summary = UnitSummary.failed(
            hour = first,
            reason = "the replay worker wrote no summary",
            expectedRuns = 120
          ),
          manifest = None,
          fromStore = false
        )
      )
    }

    "keep the pack of a replayed hour, or delete it when packs are not retained" in {
      val packs = Vector("window", "none").map { retain =>
        val fixture = new Fixture(retain = retain)
        Files.createDirectories(fixture.pack(first))
        Files.writeString(fixture.pack(first).resolve(DataLayout.ManifestFile), "{}")
        fixture.inStore(first)
        fixture.manifestIs(hour = first, manifest = Right(manifest(hour = first, runs = 80)))
        fixture.workerEnds(step = Scheduler.ReplayStep, hour = first, outcome = Left(OutOfMemory))
        fixture.summaryIs(hour = first, before = None, afterwards = None)

        fixture.scheduler.run(
          session = Session,
          hours = Vector(first),
          expectedRuns = Map.empty,
          replayOptions = options
        )
        fixture.pack(first)
      }

      packs.map(Files.exists(_)) shouldBe Vector(true, false)
    }

    "never run more replay workers at once than the settings allow" in {
      val fixture = new Fixture(retain = "window")
      val crowd = new Crowd
      doReturn(true).when(fixture.packReader).exists(any(classOf[Path]))
      doReturn(Left(ReplayError.Io("no manifest"))).when(fixture.packReader).manifest(any(classOf[Path]))
      doReturn(None).when(fixture.resultsReader).summary(session = anyString(), hour = any(classOf[HourId]))
      doAnswer(crowd.worker).when(fixture.workerLauncher).run(
        step = anyString(),
        hour = any(classOf[HourId]),
        session = anyString(),
        replayOptions = any(classOf[ReplayOptions])
      )

      fixture.scheduler.run(
        session = Session,
        hours = Vector(first, second, third, fourth),
        expectedRuns = Map.empty,
        replayOptions = options
      ).map(_.hour) shouldBe Vector(first, second, third, fourth)
      crowd.peak.get() shouldBe Limit
    }
  }
}

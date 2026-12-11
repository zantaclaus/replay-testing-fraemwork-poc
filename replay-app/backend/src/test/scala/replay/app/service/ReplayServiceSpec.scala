package replay.app.service

import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.app.TestData
import replay.app.config.AppConfig
import replay.app.db.ReplayRepository
import replay.app.image.FolderImageCatalog
import replay.app.image.HandlerLister
import replay.app.model.Replay
import replay.app.model.ReplayState
import replay.app.model.VerdictCounts
import replay.app.run.FakeChildJvm
import replay.app.run.FrameworkFiles
import scala.collection.mutable

class ReplayServiceSpec extends AnyWordSpec with Matchers {

  private val now = Instant.parse("2026-12-10T16:48:00Z")
  private val Image = "demo/task-service:demo-1"

  // An App home with one image that has the task handlers "fixture" and "other". Nothing runs: the ids that the
  // service puts into the queue are only collected.
  private final class Fixture(val home: Path, val repository: ReplayRepository) {
    val config: AppConfig = TestData.config(home)
    TestData.imageFolder(
      root = config.imagesRoot,
      folder = "demo-1",
      repository = "demo/task-service",
      tag = "demo-1",
      jarContent = "a"
    )
    val catalog = new FolderImageCatalog(config.imagesRoot)
    val childJvm = new FakeChildJvm(printed = Right(Vector("adapter fixture", "adapter other")))
    val queued: mutable.ListBuffer[String] = mutable.ListBuffer.empty
    val service = new ReplayService(
      config = config,
      repository = repository,
      imageCatalog = catalog,
      handlerLister =
        new HandlerLister(
          imageCatalog = catalog,
          childJvm = childJvm,
          runtimeLib = config.runtimeLib,
          workDirectory = home
        ),
      enqueue = id => queued += id,
      frameworkFiles = new FrameworkFiles(config.dataRoot),
      clock = Clock.fixed(now, ZoneOffset.UTC)
    )

    def start(from: String = "2026-12-01T00:00", to: String = "2026-12-01T03:00"): Replay =
      service.start(image = Image, handler = "fixture", from = from, to = to).fold(
        failure => fail(failure.message),
        identity
      )
  }

  private def withFixture[A](work: Fixture => A): A =
    TestData.withFolder { home =>
      val database = TestData.database()
      try work(new Fixture(home = home, repository = new ReplayRepository(database)))
      finally database.stop()
    }

  "ReplayService.handlers" should {
    "list the task handlers of an image" in withFixture { fixture =>
      fixture.service.handlers(Image).map { case (image, names) => image.ref.reference -> names } shouldBe
        Right(Image -> Vector("fixture", "other"))
    }

    "say that an image is not there" in withFixture { fixture =>
      fixture.service.handlers("demo/task-service:nope") shouldBe
        Left(ServiceFailure.NotFound("There is no image 'demo/task-service:nope'."))
    }
  }

  "ReplayService.start" should {
    "save a queued replay with the digest of the image, and put it into the queue" in withFixture { fixture =>
      val started = fixture.start()

      started.id should fullyMatch regex "[0-9a-f]{12}"
      started.state shouldBe ReplayState.Queued
      started.image shouldBe fixture.catalog.list().head.ref
      started.handler shouldBe "fixture"
      started.window.hourKeys shouldBe Vector("2026120100", "2026120101", "2026120102")
      started.createdAt shouldBe now
      started.startedBy shouldBe Some(TestData.User)
      started.hoursPresent shouldBe None
      fixture.repository.find(started.id) shouldBe Some(started)
      fixture.queued.toVector shouldBe Vector(started.id)
    }

    "give every replay an id of its own" in withFixture { fixture =>
      Vector.fill(50)(fixture.start().id).distinct.size shouldBe 50
    }

    "refuse a task handler that the image does not have" in withFixture { fixture =>
      fixture.service.start(
        image = Image,
        handler = "nope",
        from = "2026-12-01T00:00",
        to = "2026-12-01T03:00"
      ) shouldBe
        Left(ServiceFailure.Invalid(s"The image $Image has no task handler 'nope'."))
    }

    "refuse an image that is not there, and a time range that cannot be replayed" in withFixture { fixture =>
      fixture.service.start(
        image = "x:y",
        handler = "fixture",
        from = "2026-12-01T00:00",
        to = "2026-12-01T03:00"
      ) shouldBe
        Left(ServiceFailure.Invalid("There is no image 'x:y'."))
      fixture.service.start(
        image = Image,
        handler = "fixture",
        from = "2026-12-01T00:00",
        to = "2026-12-20T00:00"
      ) shouldBe
        Left(ServiceFailure.Invalid("The time range can be 14 days at most."))
      // The fixed clock of this spec stands at 16:48, so the hour from 16:00 is not complete yet.
      fixture.service.start(
        image = Image,
        handler = "fixture",
        from = "2026-12-10T16:00",
        to = "2026-12-10T17:00"
      ) shouldBe
        Left(ServiceFailure.Invalid("The time range must end before the current hour."))
    }

    "save nothing and queue nothing when it refuses" in withFixture { fixture =>
      fixture.service.start(image = Image, handler = "nope", from = "2026-12-01T00:00", to = "2026-12-01T03:00")

      fixture.service.list() shouldBe Vector.empty
      fixture.queued.toVector shouldBe Vector.empty
    }
  }

  "ReplayService.status" should {
    "say that a replay is not there, also for an id of another shape" in withFixture { fixture =>
      fixture.service.status("000000000000") shouldBe Left(
        ServiceFailure.NotFound("There is no replay '000000000000'.")
      )
      fixture.service.status("../../etc") shouldBe Left(ServiceFailure.NotFound("There is no replay '../../etc'."))
    }

    "tell a waiting replay its place in the queue, and how many workers are busy" in withFixture { fixture =>
      val running = TestData.replay(id = "aaaaaaaaaaaa", createdAt = now.minusSeconds(30))
      val waiting = TestData.replay(id = "bbbbbbbbbbbb", createdAt = now.minusSeconds(20))
      val last = TestData.replay(id = "cccccccccccc", createdAt = now.minusSeconds(10))
      Vector(running, waiting, last).foreach(fixture.repository.insert)

      // Nothing runs yet: the oldest replay is the next one, and the one worker of the App is free.
      fixture.service.status(running.id).map(_.queue) shouldBe
        Right(Some(QueuePlace(position = 1, workers = 1, busy = 0)))
      fixture.service.status(last.id).map(_.queue) shouldBe
        Right(Some(QueuePlace(position = 3, workers = 1, busy = 0)))

      fixture.repository.markPulling(id = running.id, at = now, hoursPresent = 0)
      val status = fixture.service.status(last.id).fold(failure => fail(failure.message), identity)

      // One replay runs, and one that was asked earlier waits: this one is the second of the queue.
      status.queue shouldBe Some(QueuePlace(position = 2, workers = 1, busy = 1))
      status.hoursSoFar shouldBe None
      status.progress shouldBe None
      status.failedPartWay shouldBe None
      // The first of the queue has position 1 while the worker is still busy.
      fixture.service.status(waiting.id).map(_.queue) shouldBe
        Right(Some(QueuePlace(position = 1, workers = 1, busy = 1)))
      // A replay that runs has no place in the queue.
      fixture.service.status(running.id).map(_.queue) shouldBe Right(None)
    }

    "say that a replay which failed before the framework started an hour did not stop part way" in withFixture {
      fixture =>
        val inPull = fixture.start()
        fixture.repository.markPulling(id = inPull.id, at = now, hoursPresent = 0)
        fixture.repository.markFailed(id = inPull.id, failure = "The pull step stopped: no warehouse", at = now)
        // The checks of the framework refused this one: it has a session, and the session started no hour.
        val inChecks = fixture.start()
        fixture.repository.markPulling(id = inChecks.id, at = now, hoursPresent = 3)
        fixture.repository.markReplaying(inChecks.id)
        TestData.write(
          fixture.config.dataRoot.resolve("sessions/20261210-164814-2a25/session.json"),
          s"""{"options": {"reportRoot": "${fixture.config.reportRoot(inChecks.id)}"}}"""
        )
        fixture.repository.markFailed(id = inChecks.id, failure = "The replay step stopped: a check", at = now)

        val status = fixture.service.status(inPull.id).fold(failure => fail(failure.message), identity)
        status.failedPartWay shouldBe Some(false)
        status.queue shouldBe None
        status.progress shouldBe None
        fixture.service.status(inChecks.id).map(_.failedPartWay) shouldBe Right(Some(false))
    }

    "say that a replay which failed after the framework started an hour stopped part way" in withFixture { fixture =>
      val replay = fixture.start()
      fixture.repository.markPulling(id = replay.id, at = now, hoursPresent = 3)
      fixture.repository.markReplaying(replay.id)
      val session = fixture.config.dataRoot.resolve("sessions/20261210-164814-2a25")
      TestData.write(
        session.resolve("session.json"),
        s"""{"options": {"reportRoot": "${fixture.config.reportRoot(replay.id)}"}}"""
      )
      TestData.write(session.resolve("units/2026120100/replay-progress.json"), """{"runsDone": 0}""")
      // While the replay runs, the question is not asked.
      fixture.service.status(replay.id).map(_.failedPartWay) shouldBe Right(None)
      fixture.repository.markFailed(
        id = replay.id,
        failure = "The App stopped while this replay was running.",
        at = now
      )

      fixture.service.status(replay.id).map(_.failedPartWay) shouldBe Right(Some(true))
    }

    "not ask the question for a replay that is done" in withFixture { fixture =>
      val replay = fixture.start()
      fixture.repository.markDone(id = replay.id, totals = VerdictCounts.empty, at = now)

      fixture.service.status(replay.id).map(_.failedPartWay) shouldBe Right(None)
    }

    "count the hours that are in the store while a replay pulls" in withFixture { fixture =>
      val replay = fixture.start()
      fixture.repository.markPulling(id = replay.id, at = now, hoursPresent = 0)
      TestData.write(fixture.config.dataRoot.resolve("store/fixture/20261201/00/manifest.json"), """{"runs": 600}""")
      TestData.write(fixture.config.dataRoot.resolve("store/fixture/20261201/02/manifest.json"), """{"runs": 500}""")

      fixture.service.status(replay.id).map(_.hoursSoFar) shouldBe Right(Some(HoursSoFar(done = 2, of = 3)))
      fixture.service.status(replay.id).map(_.progress) shouldBe Right(
        Some(
          ReplayProgress(
            hoursTotal = 3,
            hoursPulled = 2,
            hoursReplayed = 0,
            runsToReplay = None,
            runsReplayed = 0,
            soFar = VerdictCounts.empty
          )
        )
      )
    }

    "add up the hours of the framework's session while a replay replays" in withFixture { fixture =>
      val replay = fixture.start()
      fixture.repository.markPulling(id = replay.id, at = now, hoursPresent = 0)
      fixture.repository.markReplaying(replay.id)
      val data = fixture.config.dataRoot
      Vector("00" -> 600, "01" -> 400, "02" -> 500).foreach { case (hour, runs) =>
        TestData.write(data.resolve(s"store/fixture/20261201/$hour/manifest.json"), s"""{"runs": $runs}""")
      }
      val session = data.resolve("sessions/20261210-164814-2a25")
      TestData.write(
        session.resolve("session.json"),
        s"""{"options": {"reportRoot": "${fixture.config.reportRoot(replay.id)}"}}"""
      )
      TestData.write(
        session.resolve("units/2026120100/unit.json"),
        """{"runs": 600, "verdicts": {"match": 570, "mismatch": 20, "couldnt": 10}}"""
      )
      TestData.write(session.resolve("units/2026120101/replay-progress.json"), """{"runsDone": 150}""")

      fixture.service.status(replay.id).map(_.hoursSoFar) shouldBe Right(Some(HoursSoFar(done = 1, of = 3)))
      fixture.service.status(replay.id).map(_.progress) shouldBe Right(
        Some(
          ReplayProgress(
            hoursTotal = 3,
            hoursPulled = 3,
            hoursReplayed = 1,
            runsToReplay = Some(1500),
            runsReplayed = 750,
            soFar = VerdictCounts(runs = 600, matched = 570, expected = 0, mismatch = 20, couldnt = 10)
          )
        )
      )
    }

    "show a replay that is done with its counts, and without progress" in withFixture { fixture =>
      val replay = fixture.start()
      val totals = VerdictCounts(runs = 1500, matched = 1425, expected = 0, mismatch = 75, couldnt = 0)
      fixture.repository.markDone(id = replay.id, totals = totals, at = now)

      val status = fixture.service.status(replay.id).fold(failure => fail(failure.message), identity)

      status.replay.totals shouldBe Some(totals)
      status.queue shouldBe None
      status.hoursSoFar shouldBe None
      status.progress shouldBe None
      status.failedPartWay shouldBe None
    }
  }

  "ReplayService.report" should {
    // A replay that ran from `now` for two minutes, with the files that the framework leaves under its report folder.
    def done(fixture: Fixture, reportJson: String = TestData.reportJson(runs = 1500, mismatch = 75)): Replay = {
      val replay = fixture.start()
      fixture.repository.markPulling(id = replay.id, at = now, hoursPresent = 1)
      fixture.repository.markDone(
        id = replay.id,
        totals = VerdictCounts(runs = 1500, matched = 1425, expected = 0, mismatch = 75, couldnt = 0),
        at = now.plusSeconds(120)
      )
      TestData.write(fixture.config.reportRoot(replay.id).resolve("20261210-164814-2a25/report.json"), reportJson)
      TestData.write(fixture.config.reportRoot(replay.id).resolve("20261210-164814-2a25/report.html"), "<html></html>")
      replay
    }

    def pulled(fixture: Fixture, hour: String, syncMs: Long, at: Instant): Path =
      TestData.write(
        fixture.config.dataRoot.resolve(s"store/fixture/20261201/$hour/manifest.json"),
        s"""{"runs": 500, "syncMs": $syncMs, "createdAt": "$at"}"""
      )

    "give the report of a replay that is done, and where the page of the framework is" in withFixture { fixture =>
      val replay = done(fixture)

      val report = fixture.service.report(replay.id).fold(failure => fail(failure.message), identity)

      report.totals shouldBe VerdictCounts(runs = 1500, matched = 1425, expected = 0, mismatch = 75, couldnt = 0)
      report.groups.map(group => group.reason -> group.runs) shouldBe Vector("state /total changed" -> 75L)
      report.hours.map(_.hour) shouldBe Vector("2026120100", "2026120101", "2026120102")
      fixture.service.reportPage(replay.id) shouldBe
        Right(fixture.config.reportRoot(replay.id).resolve("20261210-164814-2a25/report.html"))
    }

    "count the time of a pull for the hours that were pulled for this replay" in withFixture { fixture =>
      val replay = done(fixture)
      // This hour was in the App before the replay started.
      pulled(fixture = fixture, hour = "00", syncMs = 9000, at = now.minusSeconds(3600))
      // These two were pulled while it ran. The framework itself reports no pull: it found them in its store.
      pulled(fixture = fixture, hour = "01", syncMs = 2100, at = now.plusSeconds(5))
      pulled(fixture = fixture, hour = "02", syncMs = 1900, at = now.plusSeconds(8))

      val report = fixture.service.report(replay.id).fold(failure => fail(failure.message), identity)

      report.hours.map(hour => hour.hour -> hour.syncMs) shouldBe
        Vector("2026120100" -> 0L, "2026120101" -> 2100L, "2026120102" -> 1900L)
      report.timings.syncMs shouldBe 4000L
      // The other times are the ones of the framework.
      report.timings.replayMs shouldBe 12186L
    }

    "keep the time of a pull that the framework itself counted for an hour" in withFixture { fixture =>
      // In this report the framework pulled the first hour itself, so the hour has the time of that pull.
      val reportJson = TestData
        .reportJson(runs = 1500, mismatch = 75)
        .replaceFirst("\"syncMs\": 0, \"replayMs\": 4062", "\"syncMs\": 700, \"replayMs\": 4062")
      val replay = done(fixture, reportJson = reportJson)
      pulled(fixture = fixture, hour = "00", syncMs = 9000, at = now.plusSeconds(5))
      pulled(fixture = fixture, hour = "01", syncMs = 2100, at = now.plusSeconds(8))

      val report = fixture.service.report(replay.id).fold(failure => fail(failure.message), identity)

      report.hours.map(hour => hour.hour -> hour.syncMs) shouldBe
        Vector("2026120100" -> 700L, "2026120101" -> 2100L, "2026120102" -> 0L)
      report.timings.syncMs shouldBe 2800L
    }

    "count no pull for an hour that was pulled again after the replay" in withFixture { fixture =>
      val replay = done(fixture)
      pulled(fixture = fixture, hour = "01", syncMs = 2100, at = now.plusSeconds(121))

      fixture.service.report(replay.id).map(_.timings.syncMs) shouldBe Right(0L)
    }

    "have no report for a replay that waits, runs or failed" in withFixture { fixture =>
      val waiting = fixture.start()
      val failed = fixture.start()
      fixture.repository.markFailed(id = failed.id, failure = "The pull step stopped.", at = now)

      fixture.service.report(waiting.id) shouldBe
        Left(ServiceFailure.NotFound(s"The replay ${waiting.id} has no report yet."))
      fixture.service.reportPage(waiting.id) shouldBe
        Left(ServiceFailure.NotFound(s"The replay ${waiting.id} has no report yet."))
      fixture.service.report(failed.id) shouldBe
        Left(ServiceFailure.NotFound(s"The replay ${failed.id} failed, so it has no report."))
      fixture.service.report("nope") shouldBe Left(ServiceFailure.NotFound("There is no replay 'nope'."))
    }

    "say so when the report of a done replay is gone" in withFixture { fixture =>
      val replay = fixture.start()
      fixture.repository.markDone(
        id = replay.id,
        totals = VerdictCounts(runs = 10, matched = 10, expected = 0, mismatch = 0, couldnt = 0),
        at = now
      )

      fixture.service.report(replay.id) shouldBe
        Left(ServiceFailure.NotFound(s"The report of the replay ${replay.id} is not on the server any more."))
    }

    "say why it cannot read the report of a done replay" in withFixture { fixture =>
      val replay = done(fixture = fixture, reportJson = """{"schemaVersion": 3, "totals": {"runs": "many"}}""")

      fixture.service.report(replay.id) shouldBe Left(
        ServiceFailure.Broken(
          s"The App cannot read the report of the replay ${replay.id}. The report has another shape at .totals.runs."
        )
      )
    }
  }

  "ReplayService.list" should {
    "show the newest replay first" in withFixture { fixture =>
      val older = TestData.replay(id = "aaaaaaaaaaaa", createdAt = now.minusSeconds(60))
      val newer = TestData.replay(id = "bbbbbbbbbbbb", createdAt = now)
      Vector(older, newer).foreach(fixture.repository.insert)

      fixture.service.list().map(_.replay.id) shouldBe Vector("bbbbbbbbbbbb", "aaaaaaaaaaaa")
    }

    "have no hours so far for a replay that waits, is done or failed" in withFixture { fixture =>
      val waiting = TestData.replay(id = "aaaaaaaaaaaa", createdAt = now.minusSeconds(30))
      val done = TestData.replay(id = "bbbbbbbbbbbb", createdAt = now.minusSeconds(20))
      val failed = TestData.replay(id = "cccccccccccc", createdAt = now.minusSeconds(10))
      Vector(waiting, done, failed).foreach(fixture.repository.insert)
      fixture.repository.markDone(id = done.id, totals = VerdictCounts.empty, at = now)
      fixture.repository.markFailed(id = failed.id, failure = "it failed", at = now)

      fixture.service.list().map(_.hoursSoFar) shouldBe Vector(None, None, None)
    }

    "count only the hours that were missing while a replay pulls" in withFixture { fixture =>
      val store = fixture.config.dataRoot.resolve("store/fixture/20261201")
      // Two of the five hours are in the App before the pull starts.
      Vector("00", "01").foreach(hour => TestData.write(store.resolve(s"$hour/manifest.json"), """{"runs": 600}"""))
      val replay = fixture.start(from = "2026-12-01T00:00", to = "2026-12-01T05:00")
      fixture.repository.markPulling(id = replay.id, at = now, hoursPresent = 2)

      fixture.service.list().map(_.hoursSoFar) shouldBe Vector(Some(HoursSoFar(done = 0, of = 3)))

      TestData.write(store.resolve("02/manifest.json"), """{"runs": 500}""")
      fixture.service.list().map(_.hoursSoFar) shouldBe Vector(Some(HoursSoFar(done = 1, of = 3)))

      Vector("03", "04").foreach(hour => TestData.write(store.resolve(s"$hour/manifest.json"), """{"runs": 500}"""))
      fixture.service.list().map(_.hoursSoFar) shouldBe Vector(Some(HoursSoFar(done = 3, of = 3)))
    }

    "count nothing while a replay pulls and no hour was missing" in withFixture { fixture =>
      val store = fixture.config.dataRoot.resolve("store/fixture/20261201")
      Vector("00", "01", "02").foreach(hour => TestData.write(store.resolve(s"$hour/manifest.json"), """{"runs": 9}"""))
      val replay = fixture.start()
      fixture.repository.markPulling(id = replay.id, at = now, hoursPresent = 3)

      fixture.service.list().map(_.hoursSoFar) shouldBe Vector(None)
    }

    "count the replayed hours of all hours while a replay replays" in withFixture { fixture =>
      val replay = fixture.start()
      // Two of the three hours were in the App before the pull. They count again once the replay replays.
      fixture.repository.markPulling(id = replay.id, at = now, hoursPresent = 2)
      fixture.repository.markReplaying(replay.id)
      val session = fixture.config.dataRoot.resolve("sessions/20261210-164814-2a25")
      TestData.write(
        session.resolve("session.json"),
        s"""{"options": {"reportRoot": "${fixture.config.reportRoot(replay.id)}"}}"""
      )

      fixture.service.list().map(_.hoursSoFar) shouldBe Vector(Some(HoursSoFar(done = 0, of = 3)))

      TestData.write(session.resolve("units/2026120100/unit.json"), """{"runs": 600, "verdicts": {"match": 600}}""")
      TestData.write(session.resolve("units/2026120101/unit.json"), """{"runs": 400, "verdicts": {"match": 400}}""")
      TestData.write(session.resolve("units/2026120102/replay-progress.json"), """{"runsDone": 150}""")
      fixture.service.list().map(_.hoursSoFar) shouldBe Vector(Some(HoursSoFar(done = 2, of = 3)))
    }
  }
}

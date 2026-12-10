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

    "tell a waiting replay how many replays run before it" in withFixture { fixture =>
      val running = TestData.replay(id = "aaaaaaaaaaaa", createdAt = now.minusSeconds(30))
      val waiting = TestData.replay(id = "bbbbbbbbbbbb", createdAt = now.minusSeconds(20))
      val last = TestData.replay(id = "cccccccccccc", createdAt = now.minusSeconds(10))
      Vector(running, waiting, last).foreach(fixture.repository.insert)
      fixture.repository.markPulling(id = running.id, at = now)

      val status = fixture.service.status(last.id).fold(failure => fail(failure.message), identity)

      // One replay runs, and one that was asked earlier waits.
      status.ahead shouldBe Some(2)
      status.progress shouldBe None
      status.report shouldBe None
    }

    "count the hours that are in the store while a replay pulls" in withFixture { fixture =>
      val replay = fixture.start()
      fixture.repository.markPulling(id = replay.id, at = now)
      TestData.write(fixture.config.dataRoot.resolve("store/fixture/20261201/00/manifest.json"), """{"runs": 600}""")
      TestData.write(fixture.config.dataRoot.resolve("store/fixture/20261201/02/manifest.json"), """{"runs": 500}""")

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
      fixture.repository.markPulling(id = replay.id, at = now)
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

    "show the report of a replay that is done, and where its full report is" in withFixture { fixture =>
      val replay = fixture.start()
      val totals = VerdictCounts(runs = 1500, matched = 1425, expected = 0, mismatch = 75, couldnt = 0)
      fixture.repository.markDone(id = replay.id, totals = totals, at = now)
      // The same files that the framework leaves under the report folder of the replay.
      TestData.write(
        fixture.config.reportRoot(replay.id).resolve("20261210-164814-2a25/report.json"),
        """{"session": "20261210-164814-2a25", "totals": {"runs": 1500, "verdicts": {"match": 1425, "mismatch": 75}},
          |"groups": [], "coverage": {"verdict": "no verdict", "why": [], "measured": false, "lines": 0, "coveredLines": 0}}""".stripMargin
      )
      TestData.write(fixture.config.reportRoot(replay.id).resolve("20261210-164814-2a25/report.html"), "<html></html>")

      val status = fixture.service.status(replay.id).fold(failure => fail(failure.message), identity)

      status.replay.totals shouldBe Some(totals)
      status.report.map(_.totals) shouldBe Some(totals)
      status.progress shouldBe None
      fixture.service.reportPage(replay.id) shouldBe
        Right(fixture.config.reportRoot(replay.id).resolve("20261210-164814-2a25/report.html"))
    }

    "have no full report for a replay that is not done" in withFixture { fixture =>
      val replay = fixture.start()

      fixture.service.reportPage(replay.id) shouldBe
        Left(ServiceFailure.NotFound(s"The replay ${replay.id} has no report yet."))
    }
  }

  "ReplayService.list" should {
    "show the newest replay first" in withFixture { fixture =>
      val older = TestData.replay(id = "aaaaaaaaaaaa", createdAt = now.minusSeconds(60))
      val newer = TestData.replay(id = "bbbbbbbbbbbb", createdAt = now)
      Vector(older, newer).foreach(fixture.repository.insert)

      fixture.service.list().map(_.id) shouldBe Vector("bbbbbbbbbbbb", "aaaaaaaaaaaa")
    }
  }
}

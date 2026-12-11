package replay.app.run

import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.app.TestData
import replay.app.db.ReplayRepository
import replay.app.image.FolderImageCatalog
import replay.app.model.Replay
import replay.app.model.ReplayState
import replay.app.model.VerdictCounts
import scala.collection.mutable

class ReplayRunnerSpec extends AnyWordSpec with Matchers {

  private val now = Instant.parse("2026-12-10T10:05:00Z")
  private val Id = "aaaaaaaaaaaa"

  // An App home with one image and one queued replay of that image.
  private final class Fixture(val home: Path, val repository: ReplayRepository, childJvm: ChildJvm) {
    val config = TestData.config(home)
    val imageFolder: Path =
      TestData.imageFolder(
        root = config.imagesRoot,
        folder = "demo-1",
        repository = "demo/task-service",
        tag = "demo-1",
        jarContent = "a"
      )
    val catalog = new FolderImageCatalog(config.imagesRoot)
    val queued: Replay = TestData.replay(Id).copy(image = catalog.list().head.ref)
    repository.insert(queued)
    val runner = new ReplayRunner(
      config = config,
      repository = repository,
      imageCatalog = catalog,
      childJvm = childJvm,
      frameworkFiles = new FrameworkFiles(config.dataRoot),
      clock = Clock.fixed(now, ZoneOffset.UTC)
    )

    def saved: Replay = repository.find(Id).getOrElse(fail("the replay is not in the database"))
  }

  private def withFixture[A](childJvm: ReplayRepository => FakeChildJvm)(work: (Fixture, FakeChildJvm) => A): A =
    TestData.withFolder { home =>
      val database = TestData.database()
      try {
        val repository = new ReplayRepository(database)
        val fake = childJvm(repository)
        work(new Fixture(home = home, repository = repository, childJvm = fake), fake)
      } finally database.stop()
    }

  "ReplayRunner" should {
    "pull, then replay, then save the counts of the report" in {
      val statesSeen = mutable.ListBuffer.empty[(String, Option[ReplayState])]
      withFixture(repository =>
        new FakeChildJvm(onRun = { command =>
          statesSeen += command.mainClass -> repository.find(Id).map(_.state)
          if (command.mainClass == FakeChildJvm.ReplayMain)
            FakeChildJvm.writeReport(command = command, runs = 1700, mismatch = 85)
          0
        })
      ) { (fixture, childJvm) =>
        fixture.runner.run(Id)

        statesSeen.toVector shouldBe Vector(
          FakeChildJvm.PullMain -> Some(ReplayState.Pulling),
          FakeChildJvm.ReplayMain -> Some(ReplayState.Replaying)
        )
        fixture.saved.state shouldBe ReplayState.Done
        fixture.saved.totals shouldBe Some(VerdictCounts(
          runs = 1700,
          matched = 1615,
          expected = 0,
          mismatch = 85,
          couldnt = 0
        ))
        fixture.saved.startedAt shouldBe Some(now)
        fixture.saved.finishedAt shouldBe Some(now)
        fixture.saved.failure shouldBe None
        childJvm.ran.map(_.mainClass) shouldBe Vector(FakeChildJvm.PullMain, FakeChildJvm.ReplayMain)
      }
    }

    "save how many hours were in the App before the pull, and not the ones that the pull adds" in {
      def manifest(dataRoot: Path, hour: String): Path =
        TestData.write(dataRoot.resolve(s"store/fixture/20261201/$hour/manifest.json"), """{"runs": 5}""")
      withFixture(_ =>
        new FakeChildJvm(onRun = { command =>
          // The pull adds the two hours that were missing.
          if (command.mainClass == FakeChildJvm.PullMain)
            FakeChildJvm.argument(command = command, name = "dataRoot").foreach { dataRoot =>
              Vector("01", "02").foreach(hour => manifest(dataRoot = Path.of(dataRoot), hour = hour))
            }
          else FakeChildJvm.writeReport(command = command, runs = 15, mismatch = 0)
          0
        })
      ) { (fixture, _) =>
        manifest(dataRoot = fixture.config.dataRoot, hour = "00")

        fixture.runner.run(Id)

        fixture.saved.state shouldBe ReplayState.Done
        fixture.saved.hoursPresent shouldBe Some(1)
      }
    }

    "give both steps the jars of the framework and of the image, and what the replay asks for" in
      withFixture(_ =>
        new FakeChildJvm(onRun = { command => FakeChildJvm.writeReport(command = command, runs = 10, mismatch = 0); 0 })
      ) {
        (fixture, childJvm) =>
          fixture.runner.run(Id)

          childJvm.ran.foreach { command =>
            command.classpath shouldBe Vector(
              fixture.config.runtimeLib.resolve("framework.jar"),
              fixture.imageFolder.resolve("lib").resolve("handlers.jar")
            )
            command.workDirectory shouldBe fixture.config.replayDirectory(Id)
            command.heapMb shouldBe fixture.config.heapMb
            command.arguments shouldBe Vector(
              "--agent=fixture",
              s"--dataRoot=${fixture.config.dataRoot}",
              "--from=2026120100",
              s"--reportRoot=${fixture.config.reportRoot(Id)}",
              "--source=synthetic",
              "--to=2026120103"
            )
          }
      }

    "tell the framework where the sources of an image are, when it has some" in
      withFixture(_ =>
        new FakeChildJvm(onRun = { command => FakeChildJvm.writeReport(command = command, runs = 10, mismatch = 0); 0 })
      ) {
        (fixture, childJvm) =>
          Files.createDirectories(fixture.imageFolder.resolve("sources"))

          fixture.runner.run(Id)

          childJvm.ran.map(command => FakeChildJvm.argument(command = command, name = "sourceRoots")) shouldBe
            Vector.fill(2)(Some(fixture.imageFolder.resolve("sources").toString))
      }

    "fail with the error line of the framework when the pull is refused, and not start the replay step" in
      withFixture(_ =>
        new FakeChildJvm(
          onRun = _ => 10,
          logText = _ =>
            "16:52:04 INFO    sync        agent fixture\n" +
              "16:52:05 SEVERE  SETUP: no adapter named 'fixture'. Registered adapters: other\n"
        )
      ) { (fixture, childJvm) =>
        fixture.runner.run(Id)

        fixture.saved.state shouldBe ReplayState.Failed
        fixture.saved.failure shouldBe
          Some("The pull step stopped: no adapter named 'fixture'. Registered adapters: other")
        fixture.saved.finishedAt shouldBe Some(now)
        fixture.saved.totals shouldBe None
        childJvm.ran.map(_.mainClass) shouldBe Vector(FakeChildJvm.PullMain)
      }

    "point to the log, and not repeat it, when a step ends in a way the framework did not word" in
      withFixture(_ =>
        new FakeChildJvm(
          onRun = command => if (command.mainClass == FakeChildJvm.ReplayMain) 20 else 0,
          logText = _ => "16:52:05 SEVERE  FATAL: java.lang.IllegalStateException: something from inside a run\n"
        )
      ) { (fixture, _) =>
        fixture.runner.run(Id)

        fixture.saved.state shouldBe ReplayState.Failed
        fixture.saved.failure shouldBe Some(
          "The replay step ended with exit code 20. The log on the server has the details: " +
            fixture.config.replayDirectory(Id).resolve("replay.log")
        )
      }

    "fail when the replay step ends well but leaves no report" in withFixture(_ => new FakeChildJvm()) { (fixture, _) =>
      fixture.runner.run(Id)

      fixture.saved.state shouldBe ReplayState.Failed
      fixture.saved.failure shouldBe Some("The replay ended, but it wrote no report.")
    }

    "fail when it cannot read the report of the replay step" in
      withFixture { _ =>
        new FakeChildJvm(onRun = { command =>
          if (command.mainClass == FakeChildJvm.ReplayMain)
            FakeChildJvm.argument(command = command, name = "reportRoot").foreach { reportRoot =>
              TestData.write(
                Path.of(reportRoot).resolve("20261210-164814-2a25/report.json"),
                """{"schemaVersion": 9}"""
              )
            }
          0
        })
      } { (fixture, _) =>
        fixture.runner.run(Id)

        fixture.saved.state shouldBe ReplayState.Failed
        fixture.saved.failure shouldBe Some(
          "The replay ended, but the App cannot read its report. " +
            "The report has the schema version 9, and the App reads version 3."
        )
      }

    "fail without starting anything when the image changed since the replay was asked for" in
      withFixture(_ => new FakeChildJvm()) { (fixture, childJvm) =>
        TestData.jar(file = fixture.imageFolder.resolve("lib").resolve("handlers.jar"), content = "another build")

        fixture.runner.run(Id)

        fixture.saved.state shouldBe ReplayState.Failed
        fixture.saved.failure.getOrElse("") should startWith("The image demo/task-service:demo-1 with digest sha256:")
        fixture.saved.startedAt shouldBe None
        childJvm.commands shouldBe Vector.empty
      }

    "leave a replay alone that does not wait any more" in withFixture(_ => new FakeChildJvm()) { (fixture, childJvm) =>
      fixture.repository.markFailed(id = Id, failure = "earlier", at = now)

      fixture.runner.run(Id)
      fixture.runner.run("bbbbbbbbbbbb")

      fixture.saved.failure shouldBe Some("earlier")
      childJvm.commands shouldBe Vector.empty
    }

    "not save an outcome for a replay that the stop of the App cut off" in {
      var stop: () => Unit = () => ()
      withFixture(_ => new FakeChildJvm(onRun = { _ => stop(); 143 })) { (fixture, childJvm) =>
        stop = () => fixture.runner.stop()

        fixture.runner.run(Id)

        // The state stays as it was, so that the next start of the App fails it with the reason of a stopped App.
        fixture.saved.state shouldBe ReplayState.Pulling
        fixture.saved.failure shouldBe None
        childJvm.ran.map(_.mainClass) shouldBe Vector(FakeChildJvm.PullMain)
      }
    }

    "start nothing once the App stops" in withFixture(_ => new FakeChildJvm()) { (fixture, childJvm) =>
      fixture.runner.stop()

      fixture.runner.run(Id)

      fixture.saved.state shouldBe ReplayState.Queued
      childJvm.commands shouldBe Vector.empty
    }
  }
}

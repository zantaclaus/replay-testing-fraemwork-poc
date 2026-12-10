package replay.app.run

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.Seconds
import org.scalatest.time.Span
import org.scalatest.wordspec.AnyWordSpec
import replay.app.TestData
import replay.app.db.ReplayRepository
import replay.app.image.FolderImageCatalog
import replay.app.model.ReplayState

class ReplayQueueSpec extends AnyWordSpec with Matchers with Eventually {

  implicit override val patienceConfig: PatienceConfig = PatienceConfig(timeout = Span(20, Seconds))

  private val t0 = Instant.parse("2026-12-10T10:00:00Z")

  "ReplayQueue" should {
    "after a restart fail what was running, and run what waited in the order it was asked" in TestData.withFolder {
      home =>
        val database = TestData.database()
        try {
          val repository = new ReplayRepository(database)
          val config = TestData.config(home)
          TestData.imageFolder(
            root = config.imagesRoot,
            folder = "demo-1",
            repository = "demo/task-service",
            tag = "demo-1",
            jarContent = "a"
          )
          val catalog = new FolderImageCatalog(config.imagesRoot)
          val image = catalog.list().head.ref
          // Asked in the order a, b, c, d. When the App stopped, a was replaying, and the others waited.
          Vector("dddddddddddd" -> 3L, "bbbbbbbbbbbb" -> 1L, "aaaaaaaaaaaa" -> 0L, "cccccccccccc" -> 2L).foreach {
            case (id, second) =>
              repository.insert(TestData.replay(id = id, createdAt = t0.plusSeconds(second)).copy(image = image))
          }
          repository.markPulling(id = "aaaaaaaaaaaa", at = t0, hoursPresent = 0)
          repository.markReplaying("aaaaaaaaaaaa")
          val childJvm = new FakeChildJvm(onRun = { command =>
            FakeChildJvm.writeReport(command = command, runs = 10, mismatch = 1); 0
          })
          val clock = Clock.fixed(t0.plusSeconds(60), ZoneOffset.UTC)
          val runner = new ReplayRunner(
            config = config,
            repository = repository,
            imageCatalog = catalog,
            childJvm = childJvm,
            frameworkFiles = new FrameworkFiles(config.dataRoot),
            clock = clock
          )
          val queue = new ReplayQueue(repository = repository, runner = runner, clock = clock)

          queue.recover()

          try {
            eventually {
              Vector("bbbbbbbbbbbb", "cccccccccccc", "dddddddddddd").map(id =>
                repository.find(id).map(_.state)
              ) shouldBe
                Vector.fill(3)(Some(ReplayState.Done))
            }
            repository.find("aaaaaaaaaaaa").map(replay => replay.state -> replay.failure) shouldBe
              Some(ReplayState.Failed -> Some(ReplayQueue.Interrupted))
            // Each replay has its own folder. The folders show the order, and that no two replays ran at once.
            childJvm.ran.map(command =>
              command.workDirectory.getFileName.toString -> command.mainClass
            ) shouldBe Vector(
              "bbbbbbbbbbbb" -> FakeChildJvm.PullMain,
              "bbbbbbbbbbbb" -> FakeChildJvm.ReplayMain,
              "cccccccccccc" -> FakeChildJvm.PullMain,
              "cccccccccccc" -> FakeChildJvm.ReplayMain,
              "dddddddddddd" -> FakeChildJvm.PullMain,
              "dddddddddddd" -> FakeChildJvm.ReplayMain
            )
          } finally queue.stop()
        } finally database.stop()
    }
  }
}

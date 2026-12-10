package replay.app.db

import java.time.Instant
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.app.TestData
import replay.app.model.ReplayState
import replay.app.model.VerdictCounts

class ReplayRepositorySpec extends AnyWordSpec with Matchers {

  private val t0 = Instant.parse("2026-12-10T10:00:00Z")

  private def withRepository[A](work: ReplayRepository => A): A = {
    val database = TestData.database()
    try work(new ReplayRepository(database))
    finally database.stop()
  }

  "ReplayRepository" should {
    "read back a replay as it was saved" in withRepository { repository =>
      val replay = TestData.replay(id = "aaaaaaaaaaaa", createdAt = t0)
      repository.insert(replay)

      repository.find("aaaaaaaaaaaa") shouldBe Some(replay)
      repository.find("aaaaaaaaaaaa").flatMap(_.startedBy) shouldBe Some(TestData.User)
      repository.find("bbbbbbbbbbbb") shouldBe None
    }

    "read back a replay that has no user" in withRepository { repository =>
      val replay = TestData.replay(id = "aaaaaaaaaaaa", createdAt = t0).copy(startedBy = None)
      repository.insert(replay)

      repository.find("aaaaaaaaaaaa") shouldBe Some(replay)
    }

    "list the newest replays first, and no more than asked" in withRepository { repository =>
      repository.insert(TestData.replay(id = "aaaaaaaaaaaa", createdAt = t0))
      repository.insert(TestData.replay(id = "bbbbbbbbbbbb", createdAt = t0.plusSeconds(2)))
      repository.insert(TestData.replay(id = "cccccccccccc", createdAt = t0.plusSeconds(1)))

      repository.newest(limit = 10).map(_.id) shouldBe Vector("bbbbbbbbbbbb", "cccccccccccc", "aaaaaaaaaaaa")
      repository.newest(limit = 2).map(_.id) shouldBe Vector("bbbbbbbbbbbb", "cccccccccccc")
    }

    "follow a replay from queued to done" in withRepository { repository =>
      repository.insert(TestData.replay(id = "aaaaaaaaaaaa", createdAt = t0))

      repository.find("aaaaaaaaaaaa").flatMap(_.hoursPresent) shouldBe None
      repository.markPulling(id = "aaaaaaaaaaaa", at = t0.plusSeconds(5), hoursPresent = 2)
      repository.find("aaaaaaaaaaaa").map(replay => replay.state -> replay.startedAt) shouldBe
        Some(ReplayState.Pulling -> Some(t0.plusSeconds(5)))
      repository.find("aaaaaaaaaaaa").flatMap(_.hoursPresent) shouldBe Some(2)

      repository.markReplaying("aaaaaaaaaaaa")
      repository.find("aaaaaaaaaaaa").map(_.state) shouldBe Some(ReplayState.Replaying)

      val totals = VerdictCounts(runs = 100, matched = 90, expected = 4, mismatch = 5, couldnt = 1)
      repository.markDone(id = "aaaaaaaaaaaa", totals = totals, at = t0.plusSeconds(60))
      val done = repository.find("aaaaaaaaaaaa")
      done.map(_.state) shouldBe Some(ReplayState.Done)
      done.flatMap(_.totals) shouldBe Some(totals)
      done.flatMap(_.finishedAt) shouldBe Some(t0.plusSeconds(60))
      done.flatMap(_.hoursPresent) shouldBe Some(2)
    }

    "keep the reason of a failed replay, cut to the width of its column" in withRepository { repository =>
      repository.insert(TestData.replay(id = "aaaaaaaaaaaa", createdAt = t0))

      repository.markFailed(id = "aaaaaaaaaaaa", failure = "x" * 5000, at = t0.plusSeconds(9))

      val failed = repository.find("aaaaaaaaaaaa")
      failed.map(_.state) shouldBe Some(ReplayState.Failed)
      failed.flatMap(_.failure).map(_.length) shouldBe Some(ReplayRepository.MaxFailureLength)
      failed.flatMap(_.totals) shouldBe None
    }

    "list the replays that wait, the oldest first" in withRepository { repository =>
      repository.insert(TestData.replay(id = "cccccccccccc", createdAt = t0.plusSeconds(2)))
      repository.insert(TestData.replay(id = "aaaaaaaaaaaa", createdAt = t0))
      repository.insert(TestData.replay(id = "bbbbbbbbbbbb", createdAt = t0.plusSeconds(1)))
      repository.markPulling(id = "aaaaaaaaaaaa", at = t0.plusSeconds(3), hoursPresent = 0)

      repository.queued().map(_.id) shouldBe Vector("bbbbbbbbbbbb", "cccccccccccc")
    }

    "count the replays that run before a waiting one" in withRepository { repository =>
      val first = TestData.replay(id = "aaaaaaaaaaaa", createdAt = t0)
      val second = TestData.replay(id = "bbbbbbbbbbbb", createdAt = t0.plusSeconds(1))
      val third = TestData.replay(id = "cccccccccccc", createdAt = t0.plusSeconds(2))
      Vector(first, second, third).foreach(repository.insert)

      repository.ahead(first) shouldBe Ahead(running = 0, waiting = 0)
      repository.ahead(third) shouldBe Ahead(running = 0, waiting = 2)

      // The first one runs now: it is ahead of the third as a running replay, and the second one still waits.
      repository.markPulling(id = first.id, at = t0.plusSeconds(3), hoursPresent = 0)
      repository.ahead(third) shouldBe Ahead(running = 1, waiting = 1)
      repository.markReplaying(first.id)
      repository.ahead(third) shouldBe Ahead(running = 1, waiting = 1)

      // The first one failed and the second one is done: nothing is ahead of the third any more.
      repository.markFailed(id = first.id, failure = "it failed", at = t0.plusSeconds(4))
      repository.markDone(id = second.id, totals = VerdictCounts.empty, at = t0.plusSeconds(5))
      repository.ahead(third) shouldBe Ahead(running = 0, waiting = 0)
    }

    "not count a replay that was asked later" in withRepository { repository =>
      val first = TestData.replay(id = "aaaaaaaaaaaa", createdAt = t0)
      val second = TestData.replay(id = "bbbbbbbbbbbb", createdAt = t0.plusSeconds(1))
      Vector(first, second).foreach(repository.insert)

      repository.ahead(first) shouldBe Ahead(running = 0, waiting = 0)
      // A replay that runs is ahead of every waiting one, whenever it was asked.
      repository.markPulling(id = second.id, at = t0.plusSeconds(2), hoursPresent = 0)
      repository.ahead(first) shouldBe Ahead(running = 1, waiting = 0)
    }

    "order two replays of the same millisecond by their id" in withRepository { repository =>
      val one = TestData.replay(id = "aaaaaaaaaaaa", createdAt = t0)
      val two = TestData.replay(id = "bbbbbbbbbbbb", createdAt = t0)
      Vector(two, one).foreach(repository.insert)

      repository.queued().map(_.id) shouldBe Vector("aaaaaaaaaaaa", "bbbbbbbbbbbb")
      repository.ahead(one) shouldBe Ahead(running = 0, waiting = 0)
      repository.ahead(two) shouldBe Ahead(running = 0, waiting = 1)
    }

    "fail the replays that were running, and leave the others alone" in withRepository { repository =>
      Vector("aaaaaaaaaaaa", "bbbbbbbbbbbb", "cccccccccccc", "dddddddddddd").zipWithIndex.foreach { case (id, index) =>
        repository.insert(TestData.replay(id = id, createdAt = t0.plusSeconds(index.toLong)))
      }
      repository.markPulling(id = "aaaaaaaaaaaa", at = t0, hoursPresent = 0)
      repository.markPulling(id = "bbbbbbbbbbbb", at = t0, hoursPresent = 0)
      repository.markReplaying("bbbbbbbbbbbb")
      repository.markDone(id = "cccccccccccc", totals = VerdictCounts.empty, at = t0)

      repository.failRunning(failure = "the App stopped", at = t0.plusSeconds(30)) shouldBe 2

      repository.find("aaaaaaaaaaaa").map(replay => replay.state -> replay.failure) shouldBe
        Some(ReplayState.Failed -> Some("the App stopped"))
      repository.find("bbbbbbbbbbbb").map(_.state) shouldBe Some(ReplayState.Failed)
      repository.find("cccccccccccc").map(_.state) shouldBe Some(ReplayState.Done)
      repository.find("dddddddddddd").map(_.state) shouldBe Some(ReplayState.Queued)
    }
  }
}

package replay.app.model

import java.time.LocalDateTime
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class ReplayWindowSpec extends AnyWordSpec with Matchers {

  private val now = LocalDateTime.parse("2026-12-10T16:48:00")

  "ReplayWindow.parse" should {
    "read a range of full hours" in {
      val window = ReplayWindow.parse(from = "2026-12-01T00:00", to = "2026-12-02T00:00", now = now)

      window.map(_.fromKey) shouldBe Right("2026120100")
      window.map(_.toKey) shouldBe Right("2026120200")
      window.map(_.hourCount) shouldBe Right(24)
    }

    "read a time with seconds, as some browsers send it" in {
      ReplayWindow.parse(from = "2026-12-01T00:00:00", to = "2026-12-01T01:00:00", now = now).map(_.hourCount) shouldBe
        Right(1)
    }

    "list the key of every hour, without the hour that the range ends at" in {
      ReplayWindow.parse(from = "2026-12-01T22:00", to = "2026-12-02T01:00", now = now).map(_.hourKeys) shouldBe
        Right(Vector("2026120122", "2026120123", "2026120200"))
    }

    "refuse a time that is not on a full hour" in {
      ReplayWindow.parse(from = "2026-12-01T00:30", to = "2026-12-02T00:00", now = now) shouldBe
        Left("The time range must start and end on a full hour.")
    }

    "refuse a range that ends at its start or before it" in {
      ReplayWindow.parse(from = "2026-12-02T00:00", to = "2026-12-02T00:00", now = now) shouldBe
        Left("The end of the time range must be after its start.")
      ReplayWindow.parse(from = "2026-12-02T00:00", to = "2026-12-01T00:00", now = now) shouldBe
        Left("The end of the time range must be after its start.")
    }

    "take 14 days and refuse one hour more" in {
      ReplayWindow.parse(from = "2026-11-20T00:00", to = "2026-12-04T00:00", now = now).map(_.hourCount) shouldBe
        Right(ReplayWindow.MaxHours)
      ReplayWindow.parse(from = "2026-11-20T00:00", to = "2026-12-04T01:00", now = now) shouldBe
        Left("The time range can be 14 days at most.")
    }

    "take a range that ends at the start of the current hour, and refuse one that ends later" in {
      ReplayWindow.parse(from = "2026-12-10T15:00", to = "2026-12-10T16:00", now = now).map(_.hourCount) shouldBe Right(
        1
      )
      ReplayWindow.parse(from = "2026-12-10T15:00", to = "2026-12-10T17:00", now = now) shouldBe
        Left("The time range must end before the current hour.")
    }

    "say which time it cannot read" in {
      ReplayWindow.parse(from = "yesterday", to = "2026-12-02T00:00", now = now) shouldBe
        Left("The start of the time range cannot be read. Write it like 2026-12-01T00:00.")
      ReplayWindow.parse(from = "2026-12-01T00:00", to = "", now = now) shouldBe
        Left("The end of the time range cannot be read. Write it like 2026-12-01T00:00.")
    }
  }

  "ReplayWindow.ofKeys" should {
    "read back the keys that a window wrote" in {
      val window =
        ReplayWindow(from = LocalDateTime.parse("2026-12-01T05:00"), to = LocalDateTime.parse("2026-12-03T00:00"))

      ReplayWindow.ofKeys(fromKey = window.fromKey, toKey = window.toKey) shouldBe Right(window)
    }

    "refuse a key of another shape" in {
      ReplayWindow.ofKeys(fromKey = "2026-12-01", toKey = "2026120200").isLeft shouldBe true
    }
  }
}

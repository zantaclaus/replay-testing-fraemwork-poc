package replay.cli

import java.time.LocalDate
import java.time.ZoneId
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.config.ReplayOptions
import replay.model.HourId
import replay.model.ReplayError

class WindowOptionsSpec extends AnyWordSpec with Matchers {

  private val NoWindow = ReplayError.Setup(
    "give either -Preplay.days=N or -Preplay.from=yyyyMMddHH with -Preplay.to=yyyyMMddHH"
  )

  private def hours(options: Map[String, String]): Either[ReplayError, Vector[HourId]] =
    new WindowOptions(replayOptions = ReplayOptions(options), replaySettings = TestSettings.load()).hours()

  private def hour(key: String): HourId = HourId.parse(key).toOption.get

  private def wholeDaysBefore(today: LocalDate, count: Int): Vector[HourId] =
    (count to 1 by -1).toVector.flatMap { back =>
      (0 until 24).map(clockHour => HourId(date = today.minusDays(back.toLong), hour = clockHour))
    }

  private def outOfRange(hours: Int): ReplayError =
    ReplayError.Setup(s"the window must be 1 hour to 14 days, this one is $hours hours")

  "WindowOptions" should {
    "give every hour from the first one up to the last one, which is left out" in {
      hours(Map("from" -> "2026112722", "to" -> "2026112801")) shouldBe Right(
        Vector(hour("2026112722"), hour("2026112723"), hour("2026112800"))
      )
    }

    "count whole days back from the last midnight of the production zone" in {
      // These zones are 26 hours apart, so the zone of the JVM gives the wrong day for at least one of them.
      Seq("Etc/GMT+12", "Pacific/Kiritimati").map(ZoneId.of).foreach { zone =>
        val windowOptions = new WindowOptions(
          replayOptions = ReplayOptions(Map("days" -> "2")),
          replaySettings = TestSettings.load().copy(productionZone = zone)
        )
        val before = LocalDate.now(zone)
        val asked = windowOptions.hours()
        val after = LocalDate.now(zone)

        // Midnight may pass in that zone while this runs.
        Seq(before, after).map(today => Right(wholeDaysBefore(today = today, count = 2))) should contain(asked)
      }
    }

    "accept a window of 14 days, the longest there is" in {
      hours(Map("from" -> "2026111400", "to" -> "2026112800")).map { window =>
        (window.size, window.head, window.last)
      } shouldBe Right((336, hour("2026111400"), hour("2026112723")))
      hours(Map("days" -> "14")).map(_.size) shouldBe Right(336)
    }

    "refuse a window without an hour" in {
      hours(Map("from" -> "2026112722", "to" -> "2026112722")) shouldBe Left(outOfRange(0))
      hours(Map("from" -> "2026112722", "to" -> "2026112721")) shouldBe Left(outOfRange(0))
      hours(Map("days" -> "0")) shouldBe Left(outOfRange(0))
      hours(Map("days" -> "-3")) shouldBe Left(outOfRange(0))
    }

    "refuse a window of more than 14 days" in {
      hours(Map("from" -> "2026111323", "to" -> "2026112800")) shouldBe Left(outOfRange(337))
      hours(Map("days" -> "15")) shouldBe Left(outOfRange(360))
    }

    "refuse a number of days or an hour that it cannot read" in {
      hours(Map("days" -> "two")) shouldBe Left(ReplayError.Setup("'two' is not a number of days"))
      hours(Map("from" -> "2026112722", "to" -> "tomorrow")) shouldBe Left(
        ReplayError.Setup("'tomorrow' is not an hour (expected yyyyMMddHH)")
      )
      hours(Map("from" -> "2026112724", "to" -> "2026112801")) shouldBe Left(
        ReplayError.Setup("'2026112724' is not an hour (expected yyyyMMddHH)")
      )
    }

    "refuse options that do not name one window" in {
      hours(Map.empty) shouldBe Left(NoWindow)
      hours(Map("from" -> "2026112722")) shouldBe Left(NoWindow)
      hours(Map("to" -> "2026112801")) shouldBe Left(NoWindow)
      hours(Map("days" -> "1", "from" -> "2026112722", "to" -> "2026112801")) shouldBe Left(NoWindow)
      // An option without a value counts as not given.
      hours(Map("days" -> "", "from" -> "2026112722")) shouldBe Left(NoWindow)
    }
  }
}

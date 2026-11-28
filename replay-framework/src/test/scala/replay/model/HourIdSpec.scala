package replay.model

import java.time.LocalDate
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class HourIdSpec extends AnyWordSpec with Matchers {

  "HourId" should {
    "parse a yyyyMMddHH key and print it back" in {
      HourId.parse("2026112807") shouldBe Right(HourId(date = LocalDate.of(2026, 11, 28), hour = 7))
      HourId(date = LocalDate.of(2026, 11, 28), hour = 7).key shouldBe "2026112807"
    }

    "refuse a key that is not an hour" in {
      HourId.parse("2026112824") shouldBe Left("'2026112824' is not an hour (expected yyyyMMddHH)")
      HourId.parse("20261128") shouldBe Left("'20261128' is not an hour (expected yyyyMMddHH)")
    }

    "step over midnight" in {
      val lastHour = HourId(date = LocalDate.of(2026, 11, 28), hour = 23)
      lastHour.next shouldBe HourId(date = LocalDate.of(2026, 11, 29), hour = 0)
      lastHour.next.previous shouldBe lastHour
    }

    "list a window without its end hour" in {
      val from = HourId(date = LocalDate.of(2026, 11, 28), hour = 22)
      val until = HourId(date = LocalDate.of(2026, 11, 29), hour = 1)
      HourId.range(from = from, until = until).map(_.key) shouldBe Vector("2026112822", "2026112823", "2026112900")
    }
  }
}

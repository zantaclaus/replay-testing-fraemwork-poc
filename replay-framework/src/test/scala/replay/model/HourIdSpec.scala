package replay.model

import java.time.LocalDate
import java.util.Locale
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestLocale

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

    "write its key in the same digits on every machine" in {
      // A machine that is set to Arabic with its own digits would write the hour of the day in other signs.
      TestLocale.under(Locale.forLanguageTag("ar-SA-u-nu-arab")) {
        HourId(date = LocalDate.of(2026, 11, 28), hour = 7).key
      } shouldBe "2026112807"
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

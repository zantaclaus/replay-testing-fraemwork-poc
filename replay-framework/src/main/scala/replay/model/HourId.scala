package replay.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import scala.util.Try

// One clock hour in the production time zone. It is the unit of work because it matches the warehouse partitions.
final case class HourId(
    date: LocalDate,
    hour: Int
) {
  def datadate: String = date.format(HourId.DateFormat)
  def key: String = "%s%02d".formatLocal(Locale.ROOT, datadate, hour)
  def start: LocalDateTime = date.atTime(hour, 0)
  def next: HourId = HourId.of(start.plusHours(1))
  def previous: HourId = HourId.of(start.minusHours(1))
  override def toString: String = key
}

object HourId {
  private val DateFormat = DateTimeFormatter.BASIC_ISO_DATE
  private val KeyLength = 10

  implicit val ordering: Ordering[HourId] = Ordering.by(_.key)

  def of(time: LocalDateTime): HourId = HourId(date = time.toLocalDate, hour = time.getHour)

  def parse(key: String): Either[String, HourId] = {
    val parsed =
      if (key.length == KeyLength)
        Try(HourId(date = LocalDate.parse(key.take(8), DateFormat), hour = key.drop(8).toInt)).toOption
      else None
    parsed.filter(hourId => hourId.hour >= 0 && hourId.hour < 24).toRight(
      s"'$key' is not an hour (expected yyyyMMddHH)"
    )
  }

  def range(from: HourId, until: HourId): Vector[HourId] =
    Iterator.iterate(from)(_.next).takeWhile(_.start.isBefore(until.start)).toVector
}

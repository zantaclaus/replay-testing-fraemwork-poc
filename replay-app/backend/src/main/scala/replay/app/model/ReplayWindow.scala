package replay.app.model

import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import scala.util.Try

// The time range of a replay, in the production zone. `from` is the first hour, `to` is the hour after the last one.
final case class ReplayWindow(from: LocalDateTime, to: LocalDateTime) {

  def fromKey: String = from.format(ReplayWindow.Key)

  def toKey: String = to.format(ReplayWindow.Key)

  def hourCount: Int = Duration.between(from, to).toHours.toInt

  // The key of every hour of the range, as the framework writes it: yyyyMMddHH.
  def hourKeys: Vector[String] =
    (0 until hourCount).toVector.map(index => from.plusHours(index.toLong).format(ReplayWindow.Key))
}

object ReplayWindow {
  // The framework replays 1 hour to 14 days.
  val MaxHours: Int = 14 * 24

  private val Key = DateTimeFormatter.ofPattern("yyyyMMddHH", Locale.ROOT)

  // What a page sends: 2026-12-01T00:00, with or without seconds. `now` is the time in the production zone.
  def parse(from: String, to: String, now: LocalDateTime): Either[String, ReplayWindow] =
    for {
      start <- time(text = from, what = "start")
      end <- time(text = to, what = "end")
      _ <- Either.cond(fullHour(start) && fullHour(end), (), "The time range must start and end on a full hour.")
      _ <- Either.cond(end.isAfter(start), (), "The end of the time range must be after its start.")
      window = ReplayWindow(from = start, to = end)
      _ <- Either.cond(window.hourCount <= MaxHours, (), "The time range can be 14 days at most.")
      // The hour that is running now is not complete in the warehouse yet.
      _ <- Either.cond(
        !end.isAfter(now.truncatedTo(ChronoUnit.HOURS)),
        (),
        "The time range must end before the current hour."
      )
    } yield window

  // What the database holds: two keys that the App wrote itself.
  def ofKeys(fromKey: String, toKey: String): Either[String, ReplayWindow] =
    Try(
      ReplayWindow(
        from = LocalDateTime.parse(fromKey + "00", StoredKey),
        to = LocalDateTime.parse(toKey + "00", StoredKey)
      )
    ).toEither.left.map(_ => s"the stored time range '$fromKey' to '$toKey' cannot be read")

  private val StoredKey = DateTimeFormatter.ofPattern("yyyyMMddHHmm", Locale.ROOT)

  private def time(text: String, what: String): Either[String, LocalDateTime] =
    Try(LocalDateTime.parse(text.trim)).toEither.left
      .map(_ => s"The $what of the time range cannot be read. Write it like 2026-12-01T00:00.")

  private def fullHour(time: LocalDateTime): Boolean = time == time.truncatedTo(ChronoUnit.HOURS)
}

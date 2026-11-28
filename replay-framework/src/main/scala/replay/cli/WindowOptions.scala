package replay.cli

import com.google.inject.Inject
import com.google.inject.Singleton
import java.time.LocalDateTime
import replay.config.ReplayOptions
import replay.config.ReplaySettings
import replay.model.HourId
import replay.model.ReplayError

// R1: the window of a command. Whole days ending at the last midnight, or named hours, both in the production zone.
@Singleton
class WindowOptions @Inject() (replayOptions: ReplayOptions, replaySettings: ReplaySettings) {

  private val MaxHours = 14 * 24

  def hours(): Either[ReplayError, Vector[HourId]] = {
    val today = LocalDateTime.now(replaySettings.productionZone).toLocalDate
    val asked = (replayOptions.get("days"), replayOptions.get("from"), replayOptions.get("to")) match {
      case (Some(days), None, None) =>
        days.toIntOption
          .toRight(s"'$days' is not a number of days")
          .map { count =>
            HourId.range(
              from = HourId(date = today.minusDays(count.toLong), hour = 0),
              until = HourId(date = today, hour = 0)
            )
          }
      case (None, Some(from), Some(to)) =>
        for {
          first <- HourId.parse(from)
          end <- HourId.parse(to)
        } yield HourId.range(from = first, until = end)
      case _ => Left("give either -Preplay.days=N or -Preplay.from=yyyyMMddHH with -Preplay.to=yyyyMMddHH")
    }
    asked.left.map(ReplayError.Setup(_)).flatMap { window =>
      if (window.nonEmpty && window.size <= MaxHours) Right(window)
      else Left(ReplayError.Setup(s"the window must be 1 hour to 14 days, this one is ${window.size} hours"))
    }
  }
}

package replay.progress

import com.google.inject.Inject
import com.google.inject.Singleton
import java.util.Locale
import replay.config.ReplaySettings
import replay.model.HourId
import replay.model.UnitProgress
import replay.store.PackManifest

// R16, the text: from the numbers to the lines on the console. See docs/7-live-progress.md, section 7.6.
// S2: a line is built from counts, sizes, times, hour keys and the fixed words of this class, and from nothing else.
// Every number is written for Locale.ROOT, so a line reads the same on a machine that is set to another language.
@Singleton
class ProgressLines @Inject() (replaySettings: ReplaySettings) {

  private val BytesPerMb = 1024.0 * 1024
  private val BytesPerGb = BytesPerMb * 1024
  // An hour under this size is given in MB, so that a small window does not read "0.00 GB".
  private val SmallHourBytes = 0.1 * BytesPerGb
  private val Separator = " · "
  private val InFlightLabel = "in flight"
  // A bar is drawn with plain characters, so that it reads the same on a console that is not UTF-8.
  private val BarWidth = 20

  def totals(view: StageView): String = {
    val failed = Some("%,d failed".formatLocal(Locale.ROOT, view.hoursFailed)).filter(_ => view.hoursFailed > 0)
    val speed = view.runsPerSecond.map(runs => "%,.0f runs/s".formatLocal(Locale.ROOT, runs))
    val parts = view.stage match {
      case Stage.Pull =>
        Vector(
          Some("%,d of %,d hours".formatLocal(Locale.ROOT, view.hoursDone, view.hoursTotal)),
          failed,
          Some(runs(view)),
          Some("%,.1f GB of rows".formatLocal(Locale.ROOT, view.bytes / BytesPerGb)),
          speed,
          Some("%,.0f MB/s".formatLocal(Locale.ROOT, view.bytesPerSecond / BytesPerMb)),
          Some(timeLeft(view))
        )
      case Stage.Replay =>
        Vector(
          Some("%,d of %,d hours".formatLocal(Locale.ROOT, view.hoursDone, view.hoursTotal)),
          failed,
          Some(runs(view)),
          speed,
          Some(timeLeft(view))
        )
    }
    labelled(label = view.stage.label, parts = parts.flatten)
  }

  // The hours in flight: all on one line, or with the style "bars" a line with a bar for every hour.
  // No line when no hour is in flight: there is nothing to show then.
  def inFlight(view: StageView): Vector[String] =
    if (replaySettings.progress.bars)
      view.inFlight.map(hour => labelled(label = InFlightLabel, parts = Vector(hourWithBar(hour))))
    else if (view.inFlight.nonEmpty) Vector(labelled(label = InFlightLabel, parts = view.inFlight.map(hour)))
    else Vector.empty

  def pulled(hour: HourId, manifest: PackManifest, order: Int, total: Int): String = {
    val sizes =
      if (manifest.rawBytes >= SmallHourBytes)
        "%,.2f GB of rows into %,.2f GB".formatLocal(
          Locale.ROOT,
          manifest.rawBytes / BytesPerGb,
          manifest.packBytes / BytesPerGb
        )
      else
        "%,.1f MB of rows into %,.1f MB".formatLocal(
          Locale.ROOT,
          manifest.rawBytes / BytesPerMb,
          manifest.packBytes / BytesPerMb
        )
    Vector(
      "hour %s pulled (%d/%d)".formatLocal(Locale.ROOT, hour.key, order, total),
      "%,d runs".formatLocal(Locale.ROOT, manifest.runs),
      "%s (%.1fx)".formatLocal(Locale.ROOT, sizes, manifest.compressionRatio),
      duration(manifest.syncMs)
    ).mkString(Separator)
  }

  def stalled(event: HourStalled): String = {
    val where = (event.answers, event.stage) match {
      case (true, Stage.Pull) => "the worker answers, the warehouse sends nothing"
      case (true, Stage.Replay) => "the worker answers, no run ends"
      case (false, _) => "the worker does not answer"
    }
    Vector(
      "hour %s %s STALLED".formatLocal(Locale.ROOT, event.hour.key, event.stage.noun),
      "no new data for %s at %,d of %,d runs".formatLocal(
        Locale.ROOT,
        duration(event.silentMs),
        event.runsDone,
        event.runsTotal
      ),
      where,
      "the tool keeps waiting"
    ).mkString(Separator)
  }

  def movesAgain(event: HourMovesAgain): String =
    "hour %s %s moves again after %s without data".formatLocal(
      Locale.ROOT,
      event.hour.key,
      event.stage.noun,
      duration(event.silentMs)
    )

  def counting(hoursCounted: Int, hoursTotal: Int, runs: Long): String =
    labelled(
      label = "pre-checks",
      parts = Vector(
        "counting runs",
        "%,d of %,d hours".formatLocal(Locale.ROOT, hoursCounted, hoursTotal),
        "%,d runs so far".formatLocal(Locale.ROOT, runs)
      )
    )

  private def runs(view: StageView): String =
    "%,d of %,d runs (%d%%)".formatLocal(
      Locale.ROOT,
      view.runsDone,
      view.runsTotal,
      if (view.runsTotal > 0) math.min(100L, view.runsDone * 100 / view.runsTotal) else 0L
    )

  private def timeLeft(view: StageView): String = {
    val left = view.secondsLeft.fold("time left not known") { seconds =>
      val minutes = math.max(1L, math.round(seconds / 60.0))
      if (minutes < 60) "about %d min left".formatLocal(Locale.ROOT, minutes)
      else "about %d h %02d min left".formatLocal(Locale.ROOT, minutes / 60, minutes % 60)
    }
    view.stalledHours match {
      case 0 => left
      case 1 => s"$left (1 hour stalled)"
      case more => "%s (%d hours stalled)".formatLocal(Locale.ROOT, left, more)
    }
  }

  private def hour(view: HourView): String =
    s"${view.hour.key} ${share(view = view, pattern = "%d%%")}${state(view)}"

  // The share is as wide for every hour, so that the lines of a heartbeat stand in columns.
  private def hourWithBar(view: HourView): String = {
    val filled = view.percent * BarWidth / 100
    val bar = "#" * filled + "." * (BarWidth - filled)
    s"${view.hour.key} [$bar] ${share(view = view, pattern = "%3d%%")}${state(view)}"
  }

  private def share(view: HourView, pattern: String): String = view.phase match {
    case UnitProgress.Starting => UnitProgress.Starting
    case UnitProgress.Finishing => UnitProgress.Finishing
    case _ => pattern.formatLocal(Locale.ROOT, view.percent)
  }

  private def state(view: HourView): String = view.state match {
    case HourState.Normal => ""
    case HourState.Slow => " slow"
    case HourState.Quiet(silentMs) => s" quiet ${duration(silentMs)}"
    case HourState.Stalled(silentMs) => s" STALLED ${duration(silentMs)}"
  }

  private def duration(millis: Long): String = {
    val seconds = millis / 1000
    if (seconds < 60) "%d s".formatLocal(Locale.ROOT, seconds)
    else if (seconds < 3600) "%dm %02ds".formatLocal(Locale.ROOT, seconds / 60, seconds % 60)
    else "%dh %02dm".formatLocal(Locale.ROOT, seconds / 3600, seconds % 3600 / 60)
  }

  // The label column is as wide as on every other line of the tool.
  private def labelled(label: String, parts: Vector[String]): String =
    "%-12s%s".formatLocal(Locale.ROOT, label, parts.mkString(Separator))
}

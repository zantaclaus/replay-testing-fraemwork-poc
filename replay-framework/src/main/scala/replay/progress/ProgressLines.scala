package replay.progress

import com.google.inject.Inject
import com.google.inject.Singleton
import java.util.Locale
import replay.model.HourId
import replay.model.UnitProgress
import replay.store.PackManifest

// R16, the text: from the numbers to the lines on the console. See docs/7-live-progress.md, section 7.6.
// S2: a line is built from counts, sizes, times, hour keys and the fixed words of this class, and from nothing else.
// The one line with a path names the file of the session's own lines.
// Every number is written for Locale.ROOT, so a line reads the same on a machine that is set to another language.
@Singleton
class ProgressLines @Inject() () {

  private val BytesPerMb = 1024.0 * 1024
  private val BytesPerGb = BytesPerMb * 1024
  // An hour under this size is given in MB, so that a small window does not read "0.00 GB".
  private val SmallHourBytes = 0.1 * BytesPerGb
  private val Separator = " · "
  // A bar is drawn with plain characters, so that it reads the same on a console that is not UTF-8.
  private val BarWidth = 20

  def totals(view: StageView): String =
    labelled(label = view.stage.label, parts = counts(view) ++ speeds(view) :+ timeLeft(view))

  // How far the stage is: hours, runs, and for a pull the bytes.
  def counts(view: StageView): Vector[String] = {
    val failed = Some("%,d failed".formatLocal(Locale.ROOT, view.hoursFailed)).filter(_ => view.hoursFailed > 0)
    val runs = "%,d of %,d runs (%d%%)".formatLocal(Locale.ROOT, view.runsDone, view.runsTotal, percent(view))
    val bytes = view.stage match {
      case Stage.Pull => Some("%,.1f GB of rows".formatLocal(Locale.ROOT, view.bytes / BytesPerGb))
      case Stage.Replay => None
    }
    Vector(
      Some("%,d of %,d hours".formatLocal(Locale.ROOT, view.hoursDone, view.hoursTotal)),
      failed,
      Some(runs),
      bytes
    ).flatten
  }

  // How fast the stage is: runs per second once they are known, and for a pull the bytes per second.
  def speeds(view: StageView): Vector[String] = {
    val runs = view.runsPerSecond.map(speed => "%,.0f runs/s".formatLocal(Locale.ROOT, speed))
    val bytes = view.stage match {
      case Stage.Pull => Some("%,.0f MB/s".formatLocal(Locale.ROOT, view.bytesPerSecond / BytesPerMb))
      case Stage.Replay => None
    }
    Vector(runs, bytes).flatten
  }

  // The share of the runs of a stage that is done, rounded down.
  def percent(view: StageView): Int =
    if (view.runsTotal > 0) math.min(100L, view.runsDone * 100 / view.runsTotal).toInt else 0

  // Every hour in flight has a line of its own with a bar. No line when no hour is in flight.
  def inFlight(view: StageView): Vector[String] =
    view.inFlight.map(hour => labelled(label = "in flight", parts = Vector(withBar(hour))))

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

  // For a session that prints lines because Gradle would not pass a screen on: how to get the live panel.
  val livePanel: String = labelled(
    label = "live panel",
    parts = Vector("start with ./gradlew -q --console=plain to see this session on one screen")
  )

  // For a session whose panel had the terminal: where its lines are.
  def sessionLog(file: String): String =
    labelled(label = "lines", parts = Vector(s"the lines of this session are in $file"))

  def counting(hoursCounted: Int, hoursTotal: Int, runs: Long): String =
    labelled(
      label = "pre-checks",
      parts = Vector(
        "counting runs",
        "%,d of %,d hours".formatLocal(Locale.ROOT, hoursCounted, hoursTotal),
        "%,d runs so far".formatLocal(Locale.ROOT, runs)
      )
    )

  def timeLeft(view: StageView): String = {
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

  private def withBar(view: HourView): String =
    s"${view.hour.key} ${bar(view.percent)} ${share(view)}${state(view).fold("")(word => s" $word")}"

  // A bar is rounded down, like the number next to it.
  def bar(percent: Int): String = {
    val filled = percent * BarWidth / 100
    s"[${"#" * filled}${"." * (BarWidth - filled)}]"
  }

  // The share is as wide for every hour, so that the lines of the hours stand in columns.
  def share(view: HourView): String = view.phase match {
    case UnitProgress.Starting => UnitProgress.Starting
    case UnitProgress.Finishing => UnitProgress.Finishing
    case _ => share(view.percent)
  }

  def share(percent: Int): String = "%3d%%".formatLocal(Locale.ROOT, percent)

  // The one word of an hour that is not normal.
  def state(view: HourView): Option[String] = view.state match {
    case HourState.Normal => None
    case HourState.Slow => Some("slow")
    case HourState.Quiet(silentMs) => Some(s"quiet ${duration(silentMs)}")
    case HourState.Stalled(silentMs) => Some(s"STALLED ${duration(silentMs)}")
  }

  def duration(millis: Long): String = {
    val seconds = millis / 1000
    if (seconds < 60) "%d s".formatLocal(Locale.ROOT, seconds)
    else if (seconds < 3600) "%dm %02ds".formatLocal(Locale.ROOT, seconds / 60, seconds % 60)
    else "%dh %02dm".formatLocal(Locale.ROOT, seconds / 3600, seconds % 3600 / 60)
  }

  // The label column is as wide as on every other line of the tool.
  def labelled(label: String, parts: Vector[String]): String =
    "%-12s%s".formatLocal(Locale.ROOT, label, parts.mkString(Separator))
}

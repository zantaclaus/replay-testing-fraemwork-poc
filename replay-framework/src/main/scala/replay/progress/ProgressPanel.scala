package replay.progress

import com.google.inject.Inject
import com.google.inject.Singleton
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import replay.config.ReplaySettings
import replay.model.HourId
import replay.model.UnitProgress

// One stage as the panel needs it: its numbers now, the hours of its plan, and how the ended ones ended.
final case class PanelStage(
    view: StageView,
    planned: Set[HourId],
    done: Set[HourId],
    failed: Set[HourId]
)

// A line that the console printed at once, with the time it was printed.
final case class PanelChange(
    atMs: Long,
    text: String
)

// Everything the panel shows of a session at one moment. The window also has the hours that need no work.
final case class PanelState(
    session: String,
    window: Vector[HourId],
    startedAtMs: Long,
    atMs: Long,
    pull: PanelStage,
    replay: PanelStage,
    changes: Vector[PanelChange],
    ended: Boolean
)

// R16, the panel: from the state of a session to the lines of one screen. See docs/7-live-progress.md, section 7.12.
// It is pure, and it gives plain text: the viewer adds what draws the lines in place.
// S2: a screen is built from the numbers of the view, hour keys, the session id, the fixed words of this class and
// of ProgressLines, and lines that the console has printed already.
@Singleton
class ProgressPanel @Inject() (replaySettings: ReplaySettings, progressLines: ProgressLines) {

  // The size of the terminal is not known under Gradle, so the width is fixed and a longer line is cut.
  private val Width = 110
  private val Rule = "-" * Width
  private val Gap = "   "
  private val Clock = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
  private val HoursOfDay = 24
  private val HoursInGroup = 6
  // A longer window shows this many days, from the first day that is not finished.
  private val MapDays = 14
  private val EndedLabel = "ended"

  // The work of the session on this hour is done: it is replayed, or it is in the store when the session only pulls.
  private val Finished = '#'
  private val Replaying = 'r'
  private val InStore = '='
  private val Pulling = 'p'
  private val Waiting = '.'
  private val Stalled = '!'
  private val Failed = 'x'
  private val Outside = ' '
  private val Ended = Set(Finished, Failed)
  private val PhaseWords = Set(UnitProgress.Starting, UnitProgress.Finishing)

  def screen(state: PanelState): Vector[String] = {
    // The replay waits for the pull when every hour that it still has to replay is not pulled yet.
    val toReplay = open(state.replay)
    val waitsForPull = toReplay.nonEmpty && toReplay.subsetOf(open(state.pull))
    val stages = Vector(state.pull -> false, state.replay -> waitsForPull)
      .filter { case (stage, _) => stage.planned.nonEmpty }
      .map { case (stage, waits) => block(stage = stage, waitsForPull = waits) }
    val blocks = stages :+ changes(state) :+ map(state)
    val end = Some(Vector(ended(state))).filter(_ => state.ended)
    val lines = Vector(header(state), Rule) ++ (blocks ++ end).reduce((above, below) => (above :+ "") ++ below)
    lines.map(_.take(Width).stripTrailing)
  }

  // The last screen of a session says so in its last line. The viewer ends with it.
  def ended(screen: Vector[String]): Boolean = screen.lastOption.exists(_.startsWith(label(EndedLabel)))

  private def header(state: PanelState): String = {
    val hours = if (state.window.size == 1) "1 hour" else s"${state.window.size} hours"
    val window = state.window.headOption.zip(state.window.lastOption).fold("") { case (first, last) =>
      s" · ${first.key} to ${last.next.key} ($hours)"
    }
    val right = s"${clock(state.atMs)} · ${progressLines.duration(state.atMs - state.startedAtMs)}"
    val left = s"session ${state.session}$window".take(Width - right.length - 1)
    left + " " * (Width - left.length - right.length) + right
  }

  // Two lines for the stage, and one for every hour whose worker runs right now.
  // A replay that waits for the pull has no speed of its own: a time left at the speed of its last minutes would be
  // far too long, so the line says what the stage waits for.
  private def block(stage: PanelStage, waitsForPull: Boolean): Vector[String] = {
    val view = stage.view
    val percent = progressLines.percent(view)
    val left = view.hoursTotal - view.hoursDone - view.hoursFailed
    val pace =
      if (left == 0) Vector("done")
      else if (waitsForPull) Vector("waiting for the pull")
      else progressLines.timeLeft(view) +: progressLines.speeds(view)
    val bar = s"${progressLines.bar(percent)} ${progressLines.share(percent)}$Gap"
    Vector(
      progressLines.labelled(label = view.stage.label, parts = Vector(bar + pace.head) ++ pace.tail),
      progressLines.labelled(label = "", parts = progressLines.counts(view))
    ) ++ inFlight(view)
  }

  // The hours of a stage that are neither done nor failed.
  private def open(stage: PanelStage): Set[HourId] = stage.planned -- stage.done -- stage.failed

  // The share is always a number here, so that the columns stand. The phase and the state are words at the end.
  private def inFlight(view: StageView): Vector[String] = {
    val runs = view.inFlight.map { hour =>
      "%,d of %,d runs".formatLocal(Locale.ROOT, hour.runsDone, hour.runsTotal)
    }
    val widest = runs.map(_.length).maxOption.getOrElse(0)
    view.inFlight.zip(runs).zipWithIndex.map { case ((hour, counted), index) =>
      val phase = Some(hour.phase).filter(PhaseWords)
      val words = (phase ++ progressLines.state(hour)).mkString(" · ")
      val bar = s"${hour.hour.key} ${progressLines.bar(hour.percent)} ${progressLines.share(hour.percent)}"
      label(if (index == 0) "in flight" else "") + Vector(bar, counted.padTo(widest, ' '), words).mkString(Gap)
    }
  }

  private def changes(state: PanelState): Vector[String] =
    if (state.changes.isEmpty) Vector(label("changes") + "none yet")
    else
      state.changes.zipWithIndex.map { case (change, index) =>
        label(if (index == 0) "changes" else "") + s"${clock(change.atMs)}  ${change.text}"
      }

  // The window as a map: a row for each day, a place for each hour.
  private def map(state: PanelState): Vector[String] = {
    val replays = state.replay.planned.nonEmpty
    val toPull = state.pull.planned -- state.pull.done
    val marks = state.window.map(hour => hour -> mark(hour = hour, state = state, toPull = toPull)).toMap
    val days = state.window.map(_.date).distinct
    val open = days.indexWhere(marks.filterNot { case (_, mark) => Ended(mark) }.keySet.map(_.date))
    val from = math.max(0, math.min(if (open < 0) days.size else open, days.size - MapDays))
    val shown = days.slice(from, from + MapDays)
    val part = Some(s"${Gap}days ${from + 1} to ${from + shown.size} of ${days.size}").filter(_ => days.size > MapDays)
    val scale = Vector.tabulate(HoursOfDay / HoursInGroup) { group =>
      "%02d".formatLocal(Locale.ROOT, group * HoursInGroup).padTo(HoursInGroup, ' ')
    }.mkString(" ")
    val words =
      if (replays)
        Vector(
          s"$Finished replayed",
          s"$Replaying replaying",
          s"$InStore in the store",
          s"$Pulling pulling",
          s"$Waiting waiting",
          s"$Stalled stalled",
          s"$Failed failed"
        )
      else
        Vector(
          s"$Finished in the store",
          s"$Pulling pulling",
          s"$Waiting waiting",
          s"$Stalled stalled",
          s"$Failed failed"
        )
    (label("hours") + scale + part.getOrElse("")) +:
      shown.map(day => label(day.format(DateTimeFormatter.BASIC_ISO_DATE)) + row(day = day, marks = marks)) :+
      (label("") + words.mkString(Gap))
  }

  private def row(day: LocalDate, marks: Map[HourId, Char]): String =
    Vector.range(0, HoursOfDay).map(hour => marks.getOrElse(HourId(date = day, hour = hour), Outside))
      .grouped(HoursInGroup).map(_.mkString).mkString(" ")

  // One mark for an hour: the first that applies. An hour that is neither waiting for its pull nor in flight is in
  // the store.
  private def mark(hour: HourId, state: PanelState, toPull: Set[HourId]): Char = {
    val pulling = state.pull.view.inFlight.find(_.hour == hour)
    val replaying = state.replay.view.inFlight.find(_.hour == hour)
    val stalled = (pulling ++ replaying).map(_.state).collectFirst { case stalled: HourState.Stalled => stalled }
    if (state.pull.failed(hour) || state.replay.failed(hour)) Failed
    else if (stalled.nonEmpty) Stalled
    else if (state.replay.done(hour)) Finished
    else if (replaying.nonEmpty) Replaying
    else if (pulling.nonEmpty) Pulling
    else if (toPull(hour)) Waiting
    else if (state.replay.planned.nonEmpty) InStore
    else Finished
  }

  private def ended(state: PanelState): String =
    label(EndedLabel) + s"${clock(state.atMs)} · the session ran for " +
      progressLines.duration(state.atMs - state.startedAtMs)

  private def clock(atMs: Long): String =
    Instant.ofEpochMilli(atMs).atZone(replaySettings.productionZone).format(Clock)

  private def label(text: String): String = progressLines.labelled(label = text, parts = Vector.empty)
}

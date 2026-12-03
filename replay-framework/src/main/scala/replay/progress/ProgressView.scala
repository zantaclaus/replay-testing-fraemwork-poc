package replay.progress

import com.google.inject.Inject
import com.google.inject.Singleton
import replay.config.ReplaySettings
import replay.model.HourId
import replay.model.UnitProgress

// One hour whose worker runs right now, with the file that the worker wrote last. No file yet is None.
final case class HourReading(
    hour: HourId,
    startedAtMs: Long,
    expectedRuns: Long,
    progress: Option[UnitProgress]
)

// One hour whose step ended well. workMs is 0 when no worker of this session did the work: a resumed session
// finds such hours finished. They count as done, and they are left out of every speed.
final case class HourDone(
    hour: HourId,
    runs: Long,
    bytes: Long,
    workMs: Long
)

// Everything the scheduler knows about one stage at one moment.
// runsWaiting are the runs of the hours whose worker has not started yet.
final case class StageReading(
    stage: Stage,
    atMs: Long,
    hoursTotal: Int,
    hoursFailed: Int,
    runsTotal: Long,
    runsWaiting: Long,
    done: Vector[HourDone],
    inFlight: Vector[HourReading]
)

// The work of a stage at one read: bytes received for the pull, runs replayed for the replay.
final case class WorkSample(
    atMs: Long,
    work: Long
)

// What the reads before saw of one hour in flight. Silence is counted in reads, so it grows in steps of the interval.
final case class HourTrack(
    progress: Option[UnitProgress],
    silentReads: Int,
    stalled: Boolean
)

// What one read has to know about the reads before it.
final case class StageHistory(
    startedAtMs: Option[Long],
    samples: Vector[WorkSample],
    hours: Map[HourId, HourTrack]
)

object StageHistory {
  val empty: StageHistory = StageHistory(startedAtMs = None, samples = Vector.empty, hours = Map.empty)
}

sealed trait HourState

object HourState {
  case object Normal extends HourState
  case object Slow extends HourState

  final case class Quiet(silentMs: Long) extends HourState

  final case class Stalled(silentMs: Long) extends HourState
}

// One hour in flight as the console shows it.
final case class HourView(
    hour: HourId,
    phase: String,
    percent: Int,
    runsDone: Long,
    runsTotal: Long,
    state: HourState
)

// A change that gets a line of its own, whenever the progress lines come.
sealed trait ProgressEvent

// answers: the worker still writes its file, so the silence is on the other side.
final case class HourStalled(
    stage: Stage,
    hour: HourId,
    silentMs: Long,
    runsDone: Long,
    runsTotal: Long,
    answers: Boolean
) extends ProgressEvent

final case class HourMovesAgain(
    stage: Stage,
    hour: HourId,
    silentMs: Long
) extends ProgressEvent

// The numbers of one stage at one read. A speed or a time that is not known yet is None.
final case class StageView(
    stage: Stage,
    hoursDone: Int,
    hoursTotal: Int,
    hoursFailed: Int,
    runsDone: Long,
    runsTotal: Long,
    bytes: Long,
    bytesPerSecond: Double,
    runsPerSecond: Option[Double],
    secondsLeft: Option[Long],
    stalledHours: Int,
    inFlight: Vector[HourView],
    events: Vector[ProgressEvent]
)

// R16, the numbers: from what the scheduler read to totals, speeds, the time left and the state of every hour.
// It is pure: the clock comes in with the reading. The rules are in docs/7-live-progress.md, section 7.5.
@Singleton
class ProgressView @Inject() (replaySettings: ReplaySettings) {

  import ProgressView.Tracked

  private val settings = replaySettings.progress
  private val readIntervalMs = settings.readIntervalSeconds * 1000L
  private val stalledAfterMs = settings.stalledAfterSeconds * 1000L

  // The speed in runs, and the time left, look back this far.
  private val SpeedWindowMs = 120000L
  // Before this, a speed in runs would only be noise.
  private val WarmUpMs = 30000L
  // An hour must be in flight for this long before it can be called slow.
  private val SlowAfterMs = 120000L
  private val MinHoursToCompare = 3
  // Below this many runs per second, no time left is given.
  private val MinRunsPerSecond = 0.5
  // A worker that missed this many writes of its file does not answer.
  private val MissedWrites = 5
  private val MaxPercentInFlight = 99

  def next(history: StageHistory, reading: StageReading): (StageHistory, StageView) = {
    val stage = reading.stage
    val startedAtMs = history.startedAtMs.orElse(reading.inFlight.map(_.startedAtMs).minOption)
    val tracked = reading.inFlight.sortBy(_.hour).map { hour =>
      track(stage = stage, before = history.hours.get(hour.hour), hour = hour, atMs = reading.atMs)
    }
    val worked = reading.done.filter(_.workMs > 0)

    val workNow = worked.map(done => work(stage = stage, done = done)).sum +
      tracked.flatMap(_.track.progress).map(progress => work(stage = stage, progress = progress)).sum
    // A stage rests while none of its hours is in flight: a replay that waits for the pull does. A speed that looks
    // back over a rest would be far too low. So when the stage starts, or works again, the look back begins there,
    // with the work the stage had.
    val rests = reading.inFlight.isEmpty
    val before = history.startedAtMs.fold(
      startedAtMs.map(at => WorkSample(atMs = at, work = history.samples.lastOption.fold(0L)(_.work))).toVector
    )(_ => history.samples)
    val now = WorkSample(atMs = reading.atMs, work = workNow)
    val windowStart = before.filter(_.atMs <= reading.atMs - SpeedWindowMs).lastOption.orElse(before.headOption)
    val windowRate = windowStart.fold(0.0)(from => rate(from = from, to = now))

    val runsPerSecond = startedAtMs.filter(reading.atMs - _ >= WarmUpMs).flatMap { _ =>
      stage match {
        case Stage.Replay => Some(windowRate)
        case Stage.Pull =>
          // The speed is measured in bytes and shown in runs: a run counts as the average size of the runs written.
          val runsWritten = worked.map(_.runs).sum + tracked.flatMap(_.track.progress).map(_.runsDone).sum
          val bytesWritten = worked.map(_.bytes).sum + tracked.flatMap(_.track.progress).map(_.bytesDone).sum
          Some(windowRate * runsWritten / math.max(1L, bytesWritten)).filter(_ => runsWritten > 0)
      }
    }
    val stalledHours = tracked.count(_.track.stalled)
    // A stalled hour is left out of the time left. When nothing but stalled hours is left, the time is not known.
    val runsLeft = reading.runsWaiting +
      tracked.filterNot(_.track.stalled).map(hour => math.max(0L, hour.runsTotal - hour.runsDone)).sum
    val onlyStalledLeft = runsLeft == 0 && stalledHours > 0
    val secondsLeft = runsPerSecond.filter(_ >= MinRunsPerSecond).filterNot(_ => onlyStalledLeft)
      .map(speed => math.round(runsLeft / speed))

    // The bytes since the read before show that the pull is alive right now. A replay has no bytes.
    val sinceBefore = stage match {
      case Stage.Pull => before.lastOption.fold(0.0)(from => rate(from = from, to = now))
      case Stage.Replay => 0.0
    }
    val usual = usualSpeed(stage = stage, worked = worked, tracked = tracked, atMs = reading.atMs)
    val view = StageView(
      stage = stage,
      hoursDone = reading.done.size,
      hoursTotal = reading.hoursTotal,
      hoursFailed = reading.hoursFailed,
      runsDone = reading.done.map(_.runs).sum + tracked.map(_.runsDone).sum,
      runsTotal = reading.runsTotal,
      bytes = reading.done.map(_.bytes).sum + tracked.flatMap(_.track.progress).map(_.bytes).sum,
      bytesPerSecond = sinceBefore,
      runsPerSecond = runsPerSecond,
      secondsLeft = secondsLeft,
      stalledHours = stalledHours,
      inFlight = tracked.map { hour =>
        hourView(hour = hour, state = hourState(stage = stage, hour = hour, usual = usual, atMs = reading.atMs))
      },
      events = tracked.flatMap(_.event)
    )
    val after = StageHistory(
      startedAtMs = startedAtMs.filterNot(_ => rests),
      samples = if (rests) Vector(now) else recent(samples = before :+ now, atMs = reading.atMs),
      hours = tracked.map(hour => hour.reading.hour -> hour.track).toMap
    )
    after -> view
  }

  // The panel is drawn more often than the lines are printed. Between two reads of `next` it shows the counts of
  // now, with the speeds, the time left and the state of every hour as the last of those reads left them: they need
  // its look back. Nothing is remembered here, so the silence of an hour is still counted in the reads of `next`.
  def refresh(last: Option[StageView], reading: StageReading): StageView = {
    val known = last.fold(Vector.empty[HourView])(_.inFlight)
    val inFlight = reading.inFlight.sortBy(_.hour).map { hour =>
      val before = known.find(_.hour == hour.hour)
      val counted = Tracked(
        reading = hour,
        track = HourTrack(progress = hour.progress, silentReads = 0, stalled = false),
        event = None
      )
      // A read that finds no file keeps what the screen showed of the hour before.
      before.filter(_ => hour.progress.isEmpty).getOrElse(
        hourView(
          hour = counted,
          state =
            before.fold[HourState](HourState.Normal)(shown => stateNow(shown = shown, runsDone = counted.runsDone))
        )
      )
    }
    StageView(
      stage = reading.stage,
      hoursDone = reading.done.size,
      hoursTotal = reading.hoursTotal,
      hoursFailed = reading.hoursFailed,
      runsDone = reading.done.map(_.runs).sum + inFlight.map(_.runsDone).sum,
      runsTotal = reading.runsTotal,
      bytes = reading.done.map(_.bytes).sum + reading.inFlight.flatMap(_.progress).map(_.bytes).sum,
      bytesPerSecond = last.fold(0.0)(_.bytesPerSecond),
      runsPerSecond = last.flatMap(_.runsPerSecond),
      secondsLeft = last.flatMap(_.secondsLeft),
      stalledHours = inFlight.map(_.state).collect { case stalled: HourState.Stalled => stalled }.size,
      inFlight = inFlight,
      events = Vector.empty
    )
  }

  // An hour that counts runs again is silent no more. The screen must not call it stalled next to a count that
  // rises, so it does not wait for the next read. The line that says that the hour moves again comes with that read.
  private def stateNow(shown: HourView, runsDone: Long): HourState = shown.state match {
    case _: HourState.Quiet | _: HourState.Stalled if runsDone > shown.runsDone => HourState.Normal
    case state => state
  }

  // A read is silent when the worker wrote its file again and counted nothing new, or when it writes no more.
  // A read that finds the same fresh file again says nothing: the worker has just not written since.
  private def track(stage: Stage, before: Option[HourTrack], hour: HourReading, atMs: Long): Tracked = {
    val progress = hour.progress.orElse(before.flatMap(_.progress))
    val answers = progress.exists(file => atMs - file.at <= MissedWrites * settings.workerIntervalMs)
    val quiet = HourTrack(progress = progress, silentReads = 0, stalled = false)
    before match {
      case None => Tracked(reading = hour, track = quiet, event = None)
      case Some(earlier) if counts(earlier.progress) != counts(progress) =>
        val again =
          Some(HourMovesAgain(stage = stage, hour = hour.hour, silentMs = earlier.silentReads * readIntervalMs))
        Tracked(reading = hour, track = quiet, event = again.filter(_ => earlier.stalled))
      case Some(earlier) if answers && earlier.progress.map(_.at) == progress.map(_.at) =>
        Tracked(reading = hour, track = earlier, event = None)
      case Some(earlier) =>
        val silentReads = earlier.silentReads + 1
        val silent = HourTrack(
          progress = progress,
          silentReads = silentReads,
          stalled = silentReads * readIntervalMs >= stalledAfterMs
        )
        val tracked = Tracked(reading = hour, track = silent, event = None)
        val stalled = HourStalled(
          stage = stage,
          hour = hour.hour,
          silentMs = silentReads * readIntervalMs,
          runsDone = tracked.runsDone,
          runsTotal = tracked.runsTotal,
          answers = answers
        )
        tracked.copy(event = Some(stalled).filter(_ => silent.stalled).filterNot(_ => earlier.stalled))
    }
  }

  // "Data" is everything in the file but the time it was written.
  private def counts(progress: Option[UnitProgress]): Option[UnitProgress] = progress.map(_.copy(at = 0L))

  private def work(stage: Stage, progress: UnitProgress): Long = stage match {
    case Stage.Pull => progress.bytes
    case Stage.Replay => progress.runsDone
  }

  private def work(stage: Stage, done: HourDone): Long = stage match {
    case Stage.Pull => done.bytes
    case Stage.Replay => done.runs
  }

  // Work per second between two reads. A failed hour takes its work away again, which is not a negative speed.
  private def rate(from: WorkSample, to: WorkSample): Double =
    if (to.atMs > from.atMs) math.max(0L, to.work - from.work) * 1000.0 / (to.atMs - from.atMs) else 0.0

  // Keeps the samples of the speed window, and the one before them to measure from.
  private def recent(samples: Vector[WorkSample], atMs: Long): Vector[WorkSample] = {
    val old = samples.takeWhile(_.atMs <= atMs - SpeedWindowMs)
    old.lastOption.toVector ++ samples.drop(old.size)
  }

  private def hourSpeed(stage: Stage, hour: Tracked, atMs: Long): Double =
    hour.track.progress.fold(0.0) { progress =>
      work(stage = stage, progress = progress) * 1000.0 / math.max(1L, atMs - hour.reading.startedAtMs)
    }

  private def longInFlight(hour: Tracked, atMs: Long): Boolean = atMs - hour.reading.startedAtMs >= SlowAfterMs

  // The median speed of the hours of this session, done or long enough in flight. None with too few to compare.
  private def usualSpeed(
      stage: Stage,
      worked: Vector[HourDone],
      tracked: Vector[Tracked],
      atMs: Long
  ): Option[Double] = {
    val speeds = (worked.map(done => work(stage = stage, done = done) * 1000.0 / done.workMs) ++
      tracked.filter(hour => longInFlight(hour = hour, atMs = atMs))
        .map(hour => hourSpeed(stage = stage, hour = hour, atMs = atMs))).sorted
    val middle = speeds.size / 2
    if (speeds.size < MinHoursToCompare) None
    else if (speeds.size % 2 == 1) Some(speeds(middle))
    else Some((speeds(middle - 1) + speeds(middle)) / 2)
  }

  // An hour shows one word: the first that applies of stalled, quiet and slow.
  private def hourState(stage: Stage, hour: Tracked, usual: Option[Double], atMs: Long): HourState = {
    val silentMs = hour.track.silentReads * readIntervalMs
    val slow = longInFlight(hour = hour, atMs = atMs) &&
      usual.exists(speed => hourSpeed(stage = stage, hour = hour, atMs = atMs) < settings.slowBelow * speed)
    if (hour.track.stalled) HourState.Stalled(silentMs)
    else if (hour.track.silentReads > 0) HourState.Quiet(silentMs)
    else if (slow) HourState.Slow
    else HourState.Normal
  }

  private def hourView(hour: Tracked, state: HourState): HourView = {
    // Shares are rounded down, and an hour never shows 100% before it is done.
    val percent =
      if (hour.runsTotal > 0) math.min(MaxPercentInFlight.toLong, hour.runsDone * 100 / hour.runsTotal).toInt else 0
    HourView(
      hour = hour.reading.hour,
      phase = hour.track.progress.fold(UnitProgress.Starting)(_.phase),
      percent = percent,
      runsDone = hour.runsDone,
      runsTotal = hour.runsTotal,
      state = state
    )
  }
}

object ProgressView {

  // One hour in flight with what this read made of it.
  private final case class Tracked(
      reading: HourReading,
      track: HourTrack,
      event: Option[ProgressEvent]
  ) {
    def runsDone: Long = track.progress.fold(0L)(_.runsDone)

    // A replay worker says how many runs it will replay. A sync worker does not know, so the pre-check's count is used.
    def runsTotal: Long = track.progress.map(_.runsTotal).filter(_ > 0).getOrElse(reading.expectedRuns)
  }
}

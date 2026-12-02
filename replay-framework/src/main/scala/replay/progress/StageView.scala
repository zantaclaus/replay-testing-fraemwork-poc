package replay.progress

import replay.model.HourId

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

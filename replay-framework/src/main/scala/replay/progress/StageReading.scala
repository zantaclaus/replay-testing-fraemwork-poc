package replay.progress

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

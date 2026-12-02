package replay.progress

import replay.model.HourId
import replay.model.UnitProgress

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

package replay.mock

import com.google.inject.Inject
import com.google.inject.Singleton
import replay.config.ReplaySettings
import replay.model.HourId

// The timing of the real warehouse, from docs/0-requirements.md, section 3.3:
// a query costs a large fixed time plus a small time per run, and concurrent streams slow each other down.
@Singleton
class SourceModel @Inject() (replaySettings: ReplaySettings) {

  private val model = replaySettings.mock.sourceModel

  def fetchMs(runs: Int, activeStreams: Int): Double =
    (model.fixedMs + model.perRunMs * runs) * contention(activeStreams) * model.drift

  def countMs(activeStreams: Int): Double = model.countMs * contention(activeStreams) * model.drift

  // When the run at this position of a batch arrives, counted from the start of its query. The warehouse sends
  // nothing during the fixed cost of a query and then the runs at an even pace, so a run arrives when a query
  // for the runs before it would have ended.
  def arrivalMs(position: Int, activeStreams: Int): Double = fetchMs(runs = position, activeStreams = activeStreams)

  // R16, to see a stalled hour: the real time for which the chosen hour sends nothing before this run.
  def stallMs(hour: HourId, index: Long): Long =
    if (hour.key == model.stallHour && index == model.stallAfterRuns) model.stallSeconds * 1000L else 0L

  def sleepMs(modelledMs: Double): Long = math.round(modelledMs * model.timeScale)

  // Beyond the measured stream counts the total throughput stays flat, so each stream slows down in proportion.
  private def contention(activeStreams: Int): Double = {
    val measured = model.contention
    if (activeStreams <= 1 || measured.isEmpty) 1.0
    else if (activeStreams <= measured.size) measured(activeStreams - 1)
    else measured.last * activeStreams / measured.size
  }
}

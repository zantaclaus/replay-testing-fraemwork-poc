package replay.store

import com.google.inject.Inject
import com.google.inject.Singleton
import java.nio.file.Path
import replay.adapter.ReplayAdapter
import replay.config.ReplaySettings
import replay.model.HourId

// Where everything lives: recorded data and results under the data root, reports next to the code.
// See docs/2-architecture.md, section 2.5.
@Singleton
class DataLayout @Inject() (replaySettings: ReplaySettings, replayAdapter: ReplayAdapter) {

  def dataRoot: Path = replaySettings.dataRoot

  def storeRoot: Path = dataRoot.resolve("store").resolve(replayAdapter.name)

  def packDirectory(hour: HourId): Path = storeRoot.resolve(hour.datadate).resolve(f"${hour.hour}%02d")

  def stagingRoot: Path = dataRoot.resolve("staging")

  def stagingDirectory(session: String, hour: HourId): Path = stagingRoot.resolve(session).resolve(hour.key)

  def sessionsRoot: Path = dataRoot.resolve("sessions")

  def sessionDirectory(session: String): Path = sessionsRoot.resolve(session)

  def unitDirectory(session: String, hour: HourId): Path = sessionDirectory(session).resolve("units").resolve(hour.key)

  def reportRoot: Path = replaySettings.reportRoot

  def reportDirectory(session: String): Path = reportRoot.resolve(session)

  // A few runs fetched by id for replayRun. It is not a full hour, so it never goes into the store.
  def adhocPackDirectory(session: String, hour: HourId): Path =
    sessionDirectory(session).resolve("adhoc-pack").resolve(hour.key)
}

object DataLayout {
  val RunsFile = "runs.jsonl.gz"
  val IndexFile = "runs.idx"
  val ManifestFile = "manifest.json"
  val ResultsFile = "results.jsonl.gz"
  val UnitFile = "unit.json"
  val WorkerLog = "worker.log"
  val SessionFile = "session.json"
  val WantedFile = "wanted-runs.txt"
  val CoverageFile = "coverage.exec"
  val GapsFile = "gaps.json"
  val ReportFile = "report.json"
  val ResourcesFile = "resources.csv"
}

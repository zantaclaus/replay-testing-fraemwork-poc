package replay.session

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.syntax.EncoderOps
import java.nio.file.Files
import java.nio.file.Path
import replay.adapter.ReplayAdapter
import replay.coverage.CoverageAgent
import replay.coverage.CoverageAnalyzer
import replay.coverage.CoverageMeasurement
import replay.coverage.CoverageScopeResolver
import replay.model.HourId
import replay.model.ReplayError
import replay.report.HourOutcome
import replay.report.Report
import replay.report.ReportBuilder
import replay.report.ReportInput
import replay.report.ReportWriter
import replay.report.ResourceReader
import replay.store.DataLayout
import scala.util.Try

// What happens after the last hour: merge the coverage of all workers, read the resource samples, write the reports.
@Singleton
class SessionReporter @Inject() (
    replayAdapter: ReplayAdapter,
    dataLayout: DataLayout,
    coverageAgent: CoverageAgent,
    coverageScopeResolver: CoverageScopeResolver,
    coverageAnalyzer: CoverageAnalyzer,
    resourceReader: ResourceReader,
    reportBuilder: ReportBuilder,
    reportWriter: ReportWriter
) {

  def write(
      state: SessionState,
      hours: Vector[HourId],
      outcomes: Vector[HourOutcome],
      wallMs: Long
  ): Either[ReplayError, (Report, Path)] =
    for {
      coverage <- measureCoverage(session = state.session, hours = hours)
      report = reportBuilder.build(
        ReportInput(
          session = state.session,
          hours = hours,
          outcomes = outcomes,
          wallMs = wallMs,
          coverage = coverage,
          resources = resourceReader.read(state.session),
          selectedRunsOnly = state.options.contains(SessionReporter.RunsOf)
        )
      )
      directory <- reportWriter.write(report)
      _ <- writeGaps(directory = directory, coverage = coverage)
    } yield report -> directory

  // R6: every replay worker left a coverage file for its hour. Hours without one (failed, or coverage off) add nothing.
  private def measureCoverage(
      session: String,
      hours: Vector[HourId]
  ): Either[ReplayError, Option[CoverageMeasurement]] = {
    val files = hours
      .map(hour => dataLayout.unitDirectory(session = session, hour = hour).resolve(DataLayout.CoverageFile))
      .filter(Files.isRegularFile(_))
    if (coverageAgent.enabled && files.nonEmpty)
      for {
        classes <- coverageScopeResolver.resolve(replayAdapter.coverageScope)
        measured <- coverageAnalyzer.analyze(executionFiles = files, classes = classes)
      } yield Some(measured)
    else Right(None)
  }

  private def writeGaps(directory: Path, coverage: Option[CoverageMeasurement]): Either[ReplayError, Unit] =
    Try {
      coverage.foreach(measured =>
        Files.writeString(directory.resolve(DataLayout.GapsFile), measured.gaps.asJson.spaces2)
      )
    }.toEither.left.map(error => ReplayError.Io(s"cannot write the coverage gap list: $error"))
}

object SessionReporter {
  private val RunsOf = "runsOf"
}

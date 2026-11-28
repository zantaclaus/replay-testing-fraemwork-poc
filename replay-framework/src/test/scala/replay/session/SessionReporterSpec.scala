package replay.session

import io.circe.jawn.decode
import java.nio.file.Files
import java.nio.file.Path
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.CoverageScope
import replay.adapter.ReplayAdapter
import replay.coverage.CoverageAgent
import replay.coverage.CoverageAnalyzer
import replay.coverage.CoverageGap
import replay.coverage.CoverageMeasurement
import replay.coverage.CoverageScopeResolver
import replay.coverage.ScopedClass
import replay.model.HourId
import replay.model.ReplayError
import replay.model.UnitSummary
import replay.report.HourOutcome
import replay.report.Report
import replay.report.ReportBuilder
import replay.report.ReportCoverage
import replay.report.ReportInput
import replay.report.ReportResources
import replay.report.ReportTimings
import replay.report.ReportTotals
import replay.report.ReportWindow
import replay.report.ReportWriter
import replay.report.ResourcePoint
import replay.report.ResourceReader
import replay.report.ResourceSeries
import replay.store.DataLayout

class SessionReporterSpec extends AnyWordSpec with Matchers {

  private val Session = "20261128-101500-00ff"

  private val first = HourId.parse("2026112810").toOption.get
  private val second = first.next
  private val scope = CoverageScope(packages = Seq("agent.pricing"), helperClasses = Seq.empty)
  private val classes = Vector(ScopedClass(name = "agent.pricing.PricingHandler", bytes = Array[Byte](1, 2, 3)))
  private val measured = CoverageMeasurement(
    classes = 1,
    lines = 40,
    coveredLines = 39,
    gaps = Vector(
      CoverageGap(
        className = "agent.pricing.PricingHandler",
        sourceFile = "Pricing.scala",
        line = 14,
        kind = CoverageGap.NeverRun
      )
    ),
    files = Vector.empty
  )
  private val resources = ReportResources(
    Vector(
      ResourceSeries(
        key = "diskMb",
        title = "Disk under the data root",
        unit = "MB",
        peak = 80.0,
        gapSeconds = 15.0,
        points = Vector(ResourcePoint(t = 0.0, v = 80.0))
      )
    )
  )
  private val outcomes = Vector(
    HourOutcome(
      hour = first,
      summary = UnitSummary.failed(hour = first, reason = "the replay worker wrote no summary", expectedRuns = 80),
      manifest = None,
      fromStore = true
    )
  )
  private val report = Report(
    schemaVersion = Report.SchemaVersion,
    session = Session,
    agent = "agent-a",
    createdAt = "2026-11-28T10:20:00Z",
    window = ReportWindow(from = "2026112810", to = "2026112812", hours = 2, fullDays = 0),
    totals = ReportTotals(runs = 80, verdicts = Map("couldnt" -> 80L), errorShare = 1.0),
    groups = Vector.empty,
    rules = Vector.empty,
    hours = Vector.empty,
    coverage = ReportCoverage(
      verdict = "no verdict",
      why = Vector("1 hours are not done"),
      measured = true,
      classes = 1,
      lines = 40,
      coveredLines = 39,
      gapCount = 1,
      gaps = measured.gaps,
      files = Vector.empty
    ),
    resources = resources,
    timings = ReportTimings(wallMs = 9000, syncMs = 0, replayMs = 0),
    settings = Map("workers" -> "2")
  )

  private def state(options: Map[String, String]): SessionState = SessionState(
    schemaVersion = SessionState.SchemaVersion,
    session = Session,
    agent = "agent-a",
    hours = Vector(first.key, second.key),
    fingerprint = "5f2a9c",
    options = options,
    startedAt = "2026-11-28T10:15:00"
  )

  // A reporter whose collaborators are mocks. Only the folders of the session and of the report are real.
  private final class Fixture(coverageOn: Boolean) {
    private val adapter = mock(classOf[ReplayAdapter])
    private val coverageAgent = mock(classOf[CoverageAgent])
    private val resourceReader = mock(classOf[ResourceReader])
    private val layout = new DataLayout(
      replaySettings =
        TestSettings.load(Map("dataRoot" -> Files.createTempDirectory("replay-session-reporter-spec").toString)),
      replayAdapter = adapter
    )
    val coverageScopeResolver = mock(classOf[CoverageScopeResolver])
    val coverageAnalyzer = mock(classOf[CoverageAnalyzer])
    val reportBuilder = mock(classOf[ReportBuilder])
    val reportWriter = mock(classOf[ReportWriter])
    val reportDirectory = Files.createTempDirectory("replay-session-reporter-spec-report")
    doReturn(scope).when(adapter).coverageScope
    doReturn(coverageOn).when(coverageAgent).enabled
    doReturn(resources).when(resourceReader).read(Session)
    doReturn(Right(classes)).when(coverageScopeResolver).resolve(scope)
    doReturn(report).when(reportBuilder).build(any(classOf[ReportInput]))
    doReturn(Right(reportDirectory)).when(reportWriter).write(report)

    val reporter = new SessionReporter(
      replayAdapter = adapter,
      dataLayout = layout,
      coverageAgent = coverageAgent,
      coverageScopeResolver = coverageScopeResolver,
      coverageAnalyzer = coverageAnalyzer,
      resourceReader = resourceReader,
      reportBuilder = reportBuilder,
      reportWriter = reportWriter
    )

    // The coverage file that the replay worker of an hour leaves.
    def coverageOf(hour: HourId): Path = {
      val directory = Files.createDirectories(layout.unitDirectory(session = Session, hour = hour))
      Files.write(directory.resolve("coverage.exec"), Array[Byte](9, 9))
    }

    def write(options: Map[String, String]): Either[ReplayError, (Report, Path)] =
      reporter.write(state = state(options), hours = Vector(first, second), outcomes = outcomes, wallMs = 9000)

    // What the reporter handed to the report builder.
    def input: ReportInput = {
      val captor = ArgumentCaptor.forClass(classOf[ReportInput])
      verify(reportBuilder).build(captor.capture())
      captor.getValue
    }

    def gapsFile: Path = reportDirectory.resolve("gaps.json")
  }

  private def input(coverage: Option[CoverageMeasurement], selectedRunsOnly: Boolean): ReportInput = ReportInput(
    session = Session,
    hours = Vector(first, second),
    outcomes = outcomes,
    wallMs = 9000,
    coverage = coverage,
    resources = resources,
    selectedRunsOnly = selectedRunsOnly
  )

  "SessionReporter" should {
    "merge the coverage of the hours that left some, and write the report and the list of all gaps" in {
      val fixture = new Fixture(coverageOn = true)
      val coverageFile = fixture.coverageOf(first)
      doReturn(Right(measured))
        .when(fixture.coverageAnalyzer)
        .analyze(executionFiles = Vector(coverageFile), classes = classes)

      fixture.write(Map("from" -> "2026112810")) shouldBe Right(report -> fixture.reportDirectory)

      fixture.input shouldBe input(coverage = Some(measured), selectedRunsOnly = false)
      decode[Vector[CoverageGap]](Files.readString(fixture.gapsFile)) shouldBe Right(measured.gaps)
    }

    "report without coverage when coverage is switched off" in {
      val fixture = new Fixture(coverageOn = false)
      fixture.coverageOf(first)

      fixture.write(Map.empty) shouldBe Right(report -> fixture.reportDirectory)

      fixture.input shouldBe input(coverage = None, selectedRunsOnly = false)
      verifyNoInteractions(fixture.coverageScopeResolver, fixture.coverageAnalyzer)
      Files.exists(fixture.gapsFile) shouldBe false
    }

    "report without coverage when no hour left a coverage file" in {
      val fixture = new Fixture(coverageOn = true)

      fixture.write(Map.empty) shouldBe Right(report -> fixture.reportDirectory)

      fixture.input shouldBe input(coverage = None, selectedRunsOnly = false)
      verifyNoInteractions(fixture.coverageScopeResolver, fixture.coverageAnalyzer)
      Files.exists(fixture.gapsFile) shouldBe false
    }

    "tell the report when the session replayed only the runs of an earlier session" in {
      val fixture = new Fixture(coverageOn = false)

      fixture.write(Map("runsOf" -> "20261127-090000-aaaa")) shouldBe Right(report -> fixture.reportDirectory)

      fixture.input shouldBe input(coverage = None, selectedRunsOnly = true)
    }

    "write no report when the coverage cannot be measured" in {
      val fixture = new Fixture(coverageOn = true)
      val coverageFile = fixture.coverageOf(second)
      val unreadable = ReplayError.Io("cannot read the coverage data: java.io.IOException: bad file")
      doReturn(Left(unreadable))
        .when(fixture.coverageAnalyzer)
        .analyze(executionFiles = Vector(coverageFile), classes = classes)

      fixture.write(Map.empty) shouldBe Left(unreadable)

      verifyNoInteractions(fixture.reportBuilder, fixture.reportWriter)
    }

    "fail with the error of the report writer, and write no gap list" in {
      val fixture = new Fixture(coverageOn = true)
      val coverageFile = fixture.coverageOf(first)
      val notWritten = ReplayError.Io("cannot write the report: java.nio.file.AccessDeniedException: /reports")
      doReturn(Right(measured))
        .when(fixture.coverageAnalyzer)
        .analyze(executionFiles = Vector(coverageFile), classes = classes)
      doReturn(Left(notWritten)).when(fixture.reportWriter).write(report)

      fixture.write(Map.empty) shouldBe Left(notWritten)

      Files.exists(fixture.gapsFile) shouldBe false
    }

    "say that the gap list cannot be written when the report folder is gone" in {
      val fixture = new Fixture(coverageOn = true)
      val coverageFile = fixture.coverageOf(first)
      doReturn(Right(measured))
        .when(fixture.coverageAnalyzer)
        .analyze(executionFiles = Vector(coverageFile), classes = classes)
      Files.delete(fixture.reportDirectory)

      fixture.write(Map.empty) shouldBe Left(
        ReplayError.Io(
          s"cannot write the coverage gap list: java.nio.file.NoSuchFileException: ${fixture.gapsFile}"
        )
      )
    }
  }
}

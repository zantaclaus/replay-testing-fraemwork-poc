package replay.report

import java.time.Instant
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.coverage.CoverageFacts
import replay.coverage.CoverageGap
import replay.coverage.CoverageMeasurement
import replay.coverage.CoverageResult
import replay.coverage.CoverageVerdict
import replay.coverage.FileCoverage
import replay.coverage.SourceReader
import replay.model.ComparisonRule
import replay.model.Difference
import replay.model.DifferenceKind
import replay.model.DifferenceScope
import replay.model.GroupSummary
import replay.model.HourId
import replay.model.ReasonKind
import replay.model.RuleKind
import replay.model.RuleStatus
import replay.model.RunRef
import replay.model.UnitSummary
import replay.model.Verdict
import replay.store.PackManifest
import scala.util.Try

class ReportBuilderSpec extends AnyWordSpec with Matchers {

  private val Session = "20261127-120000-00ff"
  private val TotalChanged = "state /total changed"
  private val TooSlow = "the run took longer than 1500 ms"

  // What the coverage verdict says in these specs, whatever the session looks like.
  private val verdictGiven =
    CoverageResult(verdict = "not covered", why = Vector("2 lines were never or only partly run"))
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

  private final class Fixture(rules: Seq[ComparisonRule], maxRunIdsPerGroup: Int) {
    private val adapter = mock(classOf[ReplayAdapter])
    private val coverageVerdict = mock(classOf[CoverageVerdict])
    private val sourceReader = mock(classOf[SourceReader])
    doReturn("agent-a").when(adapter).name
    doReturn(rules).when(adapter).comparisonRules
    doReturn(verdictGiven).when(coverageVerdict).decide(any(classOf[CoverageFacts]))
    doReturn(Vector("package agent.pricing", "", "class PricingHandler"))
      .when(sourceReader)
      .read(packageName = "agent.pricing", sourceFile = "Pricing.scala")

    val builder = new ReportBuilder(
      replayAdapter = adapter,
      replaySettings = TestSettings.load(
        Map(
          "warehouseQueries" -> "2",
          "batchSize" -> "500",
          "workers" -> "3",
          "jvm.heapMb" -> "512",
          "runTimeLimitMs" -> "1500",
          "retain" -> "none",
          "source" -> "synthetic",
          "report.maxRunIdsPerGroup" -> maxRunIdsPerGroup.toString,
          "report.maxCoverageGaps" -> "1"
        )
      ),
      coverageVerdict = coverageVerdict,
      sourceReader = sourceReader
    )

    // What the builder told the coverage verdict about the session.
    def facts: CoverageFacts = {
      val captor = ArgumentCaptor.forClass(classOf[CoverageFacts])
      verify(coverageVerdict).decide(captor.capture())
      captor.getValue
    }
  }

  private def hour(key: String): HourId = HourId.parse(key).toOption.get

  private def group(reasonKind: ReasonKind, reason: String, runs: Long, examples: Vector[RunRef]): GroupSummary =
    GroupSummary(
      verdict = if (reasonKind == ReasonKind.Difference) Verdict.Mismatch else Verdict.CouldntReplay,
      reasonKind = reasonKind,
      reason = reason,
      runs = runs,
      examples = examples,
      differences = Vector.empty
    )

  private def summary(key: String, verdicts: Map[String, Long], groups: Vector[GroupSummary]): UnitSummary =
    UnitSummary(
      hour = key,
      done = true,
      failure = None,
      runs = verdicts.values.sum,
      verdicts = verdicts,
      groups = groups,
      ruleHits = Map.empty,
      proposedRuleHits = Map.empty,
      replayMs = 3000,
      slowestRunMicros = 900,
      peakHeapMb = 300
    )

  private def manifest(key: String, syncMs: Long): PackManifest =
    PackManifest(
      schemaVersion = PackManifest.SchemaVersion,
      agent = "agent-a",
      hour = key,
      runs = 100,
      rawBytes = 5000000,
      packBytes = 800000,
      queries = 2,
      syncMs = syncMs,
      createdAt = "2026-11-27T12:05:00Z"
    )

  private def input(hours: Vector[HourId], outcomes: Vector[HourOutcome]): ReportInput =
    ReportInput(
      session = Session,
      hours = hours,
      outcomes = outcomes,
      wallMs = 9000,
      coverage = None,
      resources = resources,
      selectedRunsOnly = false
    )

  "ReportBuilder" should {
    "merge the hours of a session into one report" in {
      val fixture = new Fixture(
        rules = Seq(
          ComparisonRule(
            id = "R-1",
            pattern = "state:/history/*/at",
            kind = RuleKind.Ignore,
            reason = "a time stamp",
            status = RuleStatus.Approved
          ),
          ComparisonRule(
            id = "R-2",
            pattern = "state:/total",
            kind = RuleKind.ExpectedDifference,
            reason = "rounding in the new path",
            status = RuleStatus.Proposed
          ),
          ComparisonRule(
            id = "R-3",
            pattern = "state:/trace",
            kind = RuleKind.MaskedValue,
            reason = "a trace id",
            status = RuleStatus.Approved
          )
        ),
        maxRunIdsPerGroup = 3
      )
      val difference = Difference(
        scope = DifferenceScope.State,
        path = "/total",
        kind = DifferenceKind.Changed,
        recorded = Some("10"),
        replayed = Some("12"),
        ruleId = None
      )
      val first = summary(
        key = "2026112710",
        verdicts = Map("match" -> 90L, "mismatch" -> 8L, "couldnt" -> 2L),
        groups = Vector(
          group(
            reasonKind = ReasonKind.Difference,
            reason = TotalChanged,
            runs = 8,
            examples = Vector(RunRef(hour = "2026112710", runId = "r-1"), RunRef(hour = "2026112710", runId = "r-2"))
          ),
          group(
            reasonKind = ReasonKind.Timeout,
            reason = TooSlow,
            runs = 2,
            examples = Vector(RunRef(hour = "2026112710", runId = "r-9"))
          )
        )
      ).copy(ruleHits = Map("R-1" -> 40L), proposedRuleHits = Map("R-2" -> 8L))
      val second = summary(
        key = "2026112711",
        verdicts = Map("match" -> 88L, "mismatch" -> 12L),
        groups = Vector(
          group(
            reasonKind = ReasonKind.Difference,
            reason = TotalChanged,
            runs = 12,
            examples = Vector(RunRef(hour = "2026112711", runId = "r-3"), RunRef(hour = "2026112711", runId = "r-4"))
          ).copy(differences = Vector(difference))
        )
      ).copy(ruleHits = Map("R-1" -> 35L), proposedRuleHits = Map("R-2" -> 12L), replayMs = 2000, peakHeapMb = 280)
      val partlyRun = CoverageGap(
        className = "agent.pricing.PricingHandler",
        sourceFile = "Pricing.scala",
        line = 12,
        kind = CoverageGap.PartlyRun
      )
      val neverRun = partlyRun.copy(line = 14, kind = CoverageGap.NeverRun)

      // The hours arrive in the order their workers ended. The second hour was already in the store.
      val report = fixture.builder.build(
        input(
          hours = Vector(hour("2026112710"), hour("2026112711")),
          outcomes = Vector(
            HourOutcome(
              hour = hour("2026112711"),
              summary = second,
              manifest = Some(manifest(key = "2026112711", syncMs = 6000)),
              fromStore = true
            ),
            HourOutcome(
              hour = hour("2026112710"),
              summary = first,
              manifest = Some(manifest(key = "2026112710", syncMs = 4000)),
              fromStore = false
            )
          )
        ).copy(
          coverage = Some(
            CoverageMeasurement(
              classes = 3,
              lines = 40,
              coveredLines = 38,
              gaps = Vector(partlyRun, neverRun),
              files = Vector(
                FileCoverage(
                  packageName = "agent.pricing",
                  sourceFile = "Pricing.scala",
                  covered = Vector(10, 11),
                  partlyRun = Vector(12),
                  neverRun = Vector(14)
                )
              )
            )
          )
        )
      )

      // The time of the build is the only field that differs from one build to the next.
      report.copy(createdAt = "") shouldBe Report(
        schemaVersion = Report.SchemaVersion,
        session = Session,
        agent = "agent-a",
        createdAt = "",
        window = ReportWindow(from = "2026112710", to = "2026112712", hours = 2, fullDays = 0),
        totals = ReportTotals(
          runs = 200,
          verdicts = Map("match" -> 178L, "mismatch" -> 20L, "couldnt" -> 2L),
          errorShare = 0.01
        ),
        groups = Vector(
          ReportGroup(
            verdict = Verdict.Mismatch,
            reasonKind = ReasonKind.Difference,
            reason = TotalChanged,
            runs = 20,
            share = 0.1,
            firstHour = "2026112710",
            lastHour = "2026112711",
            examples = Vector(
              RunRef(hour = "2026112710", runId = "r-1"),
              RunRef(hour = "2026112710", runId = "r-2"),
              RunRef(hour = "2026112711", runId = "r-3")
            ),
            differences = Vector(difference),
            reproduce = "./gradlew replayRun -Preplay.agent=agent-a -Preplay.hour=2026112710 -Preplay.runIds=r-1,r-2"
          ),
          ReportGroup(
            verdict = Verdict.CouldntReplay,
            reasonKind = ReasonKind.Timeout,
            reason = TooSlow,
            runs = 2,
            share = 0.01,
            firstHour = "2026112710",
            lastHour = "2026112710",
            examples = Vector(RunRef(hour = "2026112710", runId = "r-9")),
            differences = Vector.empty,
            reproduce = "./gradlew replayRun -Preplay.agent=agent-a -Preplay.hour=2026112710 -Preplay.runIds=r-9"
          )
        ),
        rules = Vector(
          ReportRule(
            id = "R-1",
            pattern = "state:/history/*/at",
            kind = "ignore",
            status = "approved",
            reason = "a time stamp",
            hits = 75,
            proposedHits = 0
          ),
          ReportRule(
            id = "R-2",
            pattern = "state:/total",
            kind = "expected difference",
            status = "proposed",
            reason = "rounding in the new path",
            hits = 0,
            proposedHits = 20
          ),
          ReportRule(
            id = "R-3",
            pattern = "state:/trace",
            kind = "masked value",
            status = "approved",
            reason = "a trace id",
            hits = 0,
            proposedHits = 0
          )
        ),
        hours = Vector(
          ReportHour(
            hour = "2026112710",
            done = true,
            failure = None,
            runs = 100,
            verdicts = Map("match" -> 90L, "mismatch" -> 8L, "couldnt" -> 2L),
            syncMs = 4000,
            replayMs = 3000,
            rawBytes = 5000000,
            packBytes = 800000,
            queries = 2,
            peakHeapMb = 300
          ),
          ReportHour(
            hour = "2026112711",
            done = true,
            failure = None,
            runs = 100,
            verdicts = Map("match" -> 88L, "mismatch" -> 12L),
            syncMs = 0,
            replayMs = 2000,
            rawBytes = 5000000,
            packBytes = 800000,
            queries = 2,
            peakHeapMb = 280
          )
        ),
        coverage = ReportCoverage(
          verdict = verdictGiven.verdict,
          why = verdictGiven.why,
          measured = true,
          classes = 3,
          lines = 40,
          coveredLines = 38,
          gapCount = 2,
          gaps = Vector(partlyRun),
          files = Vector(
            ReportSourceFile(
              path = "agent/pricing/Pricing.scala",
              lines = 4,
              coveredLines = 2,
              covered = Vector(10, 11),
              partlyRun = Vector(12),
              neverRun = Vector(14),
              source = Vector("package agent.pricing", "", "class PricingHandler")
            )
          )
        ),
        resources = resources,
        timings = ReportTimings(wallMs = 9000, syncMs = 4000, replayMs = 5000),
        settings = Map(
          "warehouse.maxConcurrentQueries" -> "2",
          "sync.batchSize" -> "500",
          "workers" -> "3",
          "jvm.heapMb" -> "512",
          "runTimeLimitMs" -> "1500",
          "store.retain" -> "none",
          "source.kind" -> "synthetic"
        )
      )
      fixture.facts shouldBe CoverageFacts(
        fullDays = 0,
        unfinishedHours = 0,
        errorShare = 0.01,
        measured = true,
        gapLines = 2,
        selectedRunsOnly = false
      )
      Try(Instant.parse(report.createdAt)).isSuccess shouldBe true
    }

    "count every run of an hour that failed as a replay error" in {
      val fixture = new Fixture(rules = Seq.empty, maxRunIdsPerGroup = 3)
      val reason = "the sync worker exited with code 1, see sync.log"
      val failed = HourOutcome(
        hour = hour("2026112710"),
        summary = UnitSummary.failed(hour = hour("2026112710"), reason = reason, expectedRuns = 50),
        manifest = None,
        fromStore = false
      )

      val report = fixture.builder.build(
        input(hours = Vector(hour("2026112710")), outcomes = Vector(failed)).copy(selectedRunsOnly = true)
      )

      (report.totals, report.groups, report.hours, report.coverage, report.timings) shouldBe ((
        ReportTotals(runs = 50, verdicts = Map("couldnt" -> 50L), errorShare = 1.0),
        Vector(
          ReportGroup(
            verdict = Verdict.CouldntReplay,
            reasonKind = ReasonKind.UnitFailed,
            reason = reason,
            runs = 50,
            share = 1.0,
            firstHour = "2026112710",
            lastHour = "2026112710",
            examples = Vector.empty,
            differences = Vector.empty,
            reproduce = ""
          )
        ),
        Vector(
          ReportHour(
            hour = "2026112710",
            done = false,
            failure = Some(reason),
            runs = 50,
            verdicts = Map("couldnt" -> 50L),
            syncMs = 0,
            replayMs = 0,
            rawBytes = 0,
            packBytes = 0,
            queries = 0,
            peakHeapMb = 0
          )
        ),
        ReportCoverage(
          verdict = verdictGiven.verdict,
          why = verdictGiven.why,
          measured = false,
          classes = 0,
          lines = 0,
          coveredLines = 0,
          gapCount = 0,
          gaps = Vector.empty,
          files = Vector.empty
        ),
        ReportTimings(wallMs = 9000, syncMs = 0, replayMs = 0)
      ))
      fixture.facts shouldBe CoverageFacts(
        fullDays = 0,
        unfinishedHours = 1,
        errorShare = 1.0,
        measured = false,
        gapLines = 0,
        selectedRunsOnly = true
      )
    }

    "count a day as full only when all 24 of its hours are in the window" in {
      val fixture = new Fixture(rules = Seq.empty, maxRunIdsPerGroup = 3)
      val twoDaysAndAnHour = HourId.range(from = hour("2026112600"), until = hour("2026112801"))

      fixture.builder.build(input(hours = twoDaysAndAnHour, outcomes = Vector.empty)).window shouldBe
        ReportWindow(from = "2026112600", to = "2026112801", hours = 49, fullDays = 2)
      fixture.facts shouldBe CoverageFacts(
        fullDays = 2,
        unfinishedHours = 0,
        errorShare = 0.0,
        measured = false,
        gapLines = 0,
        selectedRunsOnly = false
      )
    }

    "give an empty window and no shares for a session without hours" in {
      val fixture = new Fixture(rules = Seq.empty, maxRunIdsPerGroup = 3)

      val report = fixture.builder.build(input(hours = Vector.empty, outcomes = Vector.empty))

      (report.window, report.totals, report.groups, report.hours) shouldBe ((
        ReportWindow(from = "", to = "", hours = 0, fullDays = 0),
        ReportTotals(runs = 0, verdicts = Map.empty, errorShare = 0.0),
        Vector.empty,
        Vector.empty
      ))
    }

    "name at most three runs, all of one hour, in the command that reproduces a reason" in {
      val fixture = new Fixture(rules = Seq.empty, maxRunIdsPerGroup = 10)
      def differing(key: String, runIds: Vector[String]): HourOutcome = HourOutcome(
        hour = hour(key),
        summary = summary(
          key = key,
          verdicts = Map("mismatch" -> runIds.size.toLong),
          groups = Vector(
            group(
              reasonKind = ReasonKind.Difference,
              reason = TotalChanged,
              runs = runIds.size.toLong,
              examples = runIds.map(runId => RunRef(hour = key, runId = runId))
            )
          )
        ),
        manifest = None,
        fromStore = true
      )

      val report = fixture.builder.build(
        input(
          hours = Vector(hour("2026112710"), hour("2026112711")),
          outcomes = Vector(
            differing(key = "2026112710", runIds = Vector("r-1", "r-2", "r-3", "r-4")),
            differing(key = "2026112711", runIds = Vector("r-5"))
          )
        )
      )

      report.groups.map(group => (group.examples.map(_.runId), group.reproduce)) shouldBe Vector((
        Vector("r-1", "r-2", "r-3", "r-4", "r-5"),
        "./gradlew replayRun -Preplay.agent=agent-a -Preplay.hour=2026112710 -Preplay.runIds=r-1,r-2,r-3"
      ))
    }
  }
}

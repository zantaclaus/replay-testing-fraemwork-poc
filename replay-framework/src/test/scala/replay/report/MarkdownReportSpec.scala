package replay.report

import java.util.Locale
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestLocale
import replay.coverage.CoverageGap
import replay.model.ReasonKind
import replay.model.RunRef
import replay.model.Verdict

class MarkdownReportSpec extends AnyWordSpec with Matchers {

  private val Reproduce = "./gradlew replayRun -Preplay.agent=agent-a -Preplay.hour=2026112500 -Preplay.runIds=r-1"

  private val markdownReport = new MarkdownReport

  private def group(verdict: Verdict, reasonKind: ReasonKind, reason: String, runs: Long, share: Double): ReportGroup =
    ReportGroup(
      verdict = verdict,
      reasonKind = reasonKind,
      reason = reason,
      runs = runs,
      share = share,
      firstHour = "2026112500",
      lastHour = "2026112723",
      examples = Vector(RunRef(hour = "2026112500", runId = "r-1")),
      differences = Vector.empty,
      reproduce = Reproduce
    )

  private def rule(id: String, status: String, reason: String, hits: Long, proposedHits: Long): ReportRule =
    ReportRule(
      id = id,
      pattern = "state:/history/*/at",
      kind = "ignore",
      status = status,
      reason = reason,
      hits = hits,
      proposedHits = proposedHits
    )

  private def hour(key: String, done: Boolean, failure: Option[String]): ReportHour =
    ReportHour(
      hour = key,
      done = done,
      failure = failure,
      runs = 60,
      verdicts = Map("match" -> 60L),
      syncMs = 4000,
      replayMs = 3000,
      rawBytes = 5000000,
      packBytes = 800000,
      queries = 2,
      peakHeapMb = 300
    )

  private def gap(line: Int, kind: String): CoverageGap =
    CoverageGap(className = "agent.pricing.PricingHandler", sourceFile = "Pricing.scala", line = line, kind = kind)

  private def sourceFile(partlyRun: Vector[Int], neverRun: Vector[Int]): ReportSourceFile =
    ReportSourceFile(
      path = "agent/pricing/Pricing.scala",
      lines = 40,
      coveredLines = 38,
      covered = Vector(10, 11),
      partlyRun = partlyRun,
      neverRun = neverRun,
      source = Vector.empty
    )

  private val report = Report(
    schemaVersion = Report.SchemaVersion,
    session = "20261128-101500-00ff",
    agent = "agent-a",
    createdAt = "2026-11-28T10:20:00Z",
    window = ReportWindow(from = "2026112500", to = "2026112800", hours = 72, fullDays = 3),
    totals = ReportTotals(
      runs = 200,
      verdicts = Map("match" -> 150L, "expected" -> 20L, "mismatch" -> 25L, "couldnt" -> 5L),
      errorShare = 0.025
    ),
    groups = Vector(
      group(
        verdict = Verdict.Mismatch,
        reasonKind = ReasonKind.Difference,
        reason = "state /total changed",
        runs = 25,
        share = 0.125
      ),
      group(
        verdict = Verdict.CouldntReplay,
        reasonKind = ReasonKind.UnitFailed,
        reason = "the replay worker exited with code 1 | see replay.log",
        runs = 5,
        share = 0.025
      ).copy(firstHour = "2026112612", examples = Vector.empty, reproduce = "")
    ),
    rules = Vector(
      rule(id = "R-1", status = "approved", reason = "a time stamp", hits = 20, proposedHits = 0),
      rule(id = "R-2", status = "approved", reason = "a trace id", hits = 0, proposedHits = 0),
      rule(id = "R-3", status = "proposed", reason = "rounding | new path", hits = 0, proposedHits = 25)
    ),
    hours = Vector(
      hour(key = "2026112500", done = true, failure = None),
      hour(key = "2026112612", done = false, failure = Some("the replay worker exited with code 1")),
      hour(key = "2026112613", done = false, failure = None)
    ),
    coverage = ReportCoverage(
      verdict = "not covered",
      why = Vector("2 lines were never or only partly run"),
      measured = true,
      classes = 3,
      lines = 40,
      coveredLines = 38,
      gapCount = 2,
      gaps = Vector(gap(line = 12, kind = "partly run"), gap(line = 14, kind = "never run")),
      files = Vector(sourceFile(partlyRun = Vector(12), neverRun = Vector(14)))
    ),
    resources = ReportResources(
      Vector(
        ResourceSeries(
          key = "processMb",
          title = "Process memory of all JVMs",
          unit = "MB",
          peak = 1536.4,
          gapSeconds = 15.0,
          points = Vector(ResourcePoint(t = 0.0, v = 300.0), ResourcePoint(t = 5.0, v = 1536.4))
        )
      )
    ),
    timings = ReportTimings(wallMs = 65400, syncMs = 30000, replayMs = 90000),
    settings = Map("workers" -> "2")
  )

  private def text(lines: Vector[String]): String = lines.mkString(start = "", sep = "\n", end = "\n")

  "MarkdownReport" should {
    "write the same report on a machine that is set to German" in {
      // With a decimal comma the shares would read "2,50%" and the peaks "1.536 MB".
      TestLocale.under(Locale.GERMANY)(markdownReport.render(report)) shouldBe
        TestLocale.under(Locale.ROOT)(markdownReport.render(report))
    }

    "render the verdicts, the reasons, the rules, the coverage, the resources and the failed hours" in {
      markdownReport.render(report) shouldBe text(
        Vector(
          "# Replay report: agent-a",
          "",
          "- Session: `20261128-101500-00ff`",
          "- Window: 2026112500 to 2026112800 (72 hours, 3 full days)",
          "- Recorded runs: 200",
          "- Wall time: 65 s",
          "- Coverage: not covered (2 lines were never or only partly run)",
          "- Error share: 2.50%",
          "",
          "## Verdicts",
          "",
          "| Verdict | Runs | Share |",
          "|---|---:|---:|",
          "| Match | 150 | 75.00% |",
          "| Expected difference | 20 | 10.00% |",
          "| Mismatch | 25 | 12.50% |",
          "| Couldn't replay | 5 | 2.50% |",
          "",
          "## Runs that are not a Match, by reason (top 2 of 2)",
          "",
          "| Verdict | Reason | Runs | Share | First hour | Reproduce |",
          "|---|---|---:|---:|---|---|",
          s"| Mismatch | difference: state /total changed | 25 | 12.50% | 2026112500 | `$Reproduce` |",
          "| Couldn't replay | unit failed: the replay worker exited with code 1 \\| see replay.log | 5 | 2.50% | " +
            "2026112612 | `` |",
          "",
          "## Comparison rules",
          "",
          "| Rule | Kind | Status | Pattern | Reason | Runs hit |",
          "|---|---|---|---|---|---:|",
          "| R-1 | ignore | approved | `state:/history/*/at` | a time stamp | 20 |",
          "| R-2 | ignore | approved | `state:/history/*/at` | a trace id | 0 |",
          "| R-3 | ignore | proposed | `state:/history/*/at` | rounding \\| new path | would cover 25 |",
          "",
          "Approved rules that were never used: R-2",
          "",
          "## Coverage",
          "",
          "- Verdict: not covered (2 lines were never or only partly run)",
          "- 38 of 40 lines in 3 classes were reached. 2 lines have a gap (all of them are in gaps.json).",
          "",
          "| Source file | Lines with code | Covered | Partly run | Never run |",
          "|---|---:|---:|---|---|",
          "| agent/pricing/Pricing.scala | 40 | 38 | 12 | 14 |",
          "",
          "| Class | Source line | Gap |",
          "|---|---|---|",
          "| `agent.pricing.PricingHandler` | Pricing.scala:12 | partly run |",
          "| `agent.pricing.PricingHandler` | Pricing.scala:14 | never run |",
          "",
          "## Resources",
          "",
          "| Measure | Peak | Points |",
          "|---|---:|---:|",
          "| Process memory of all JVMs | 1,536 MB | 2 |",
          "",
          "## Hours that failed",
          "",
          "- 2026112612: the replay worker exited with code 1",
          "- 2026112613: failed"
        )
      )
    }

    "say so when no run differs, no rule exists, nothing was measured and no hour failed" in {
      val quiet = report.copy(
        totals = ReportTotals(runs = 0, verdicts = Map.empty, errorShare = 0.0),
        groups = Vector.empty,
        rules = Vector.empty,
        hours = Vector(hour(key = "2026112500", done = true, failure = None)),
        coverage = ReportCoverage(
          verdict = "no verdict",
          why = Vector("only selected runs were replayed, not the full window", "coverage was not measured"),
          measured = false,
          classes = 0,
          lines = 0,
          coveredLines = 0,
          gapCount = 0,
          gaps = Vector.empty,
          files = Vector.empty
        ),
        resources = ReportResources(Vector.empty)
      )

      markdownReport.render(quiet) shouldBe text(
        Vector(
          "# Replay report: agent-a",
          "",
          "- Session: `20261128-101500-00ff`",
          "- Window: 2026112500 to 2026112800 (72 hours, 3 full days)",
          "- Recorded runs: 0",
          "- Wall time: 65 s",
          "- Coverage: no verdict (only selected runs were replayed, not the full window; coverage was not measured)",
          "- Error share: 0.00%",
          "",
          "## Verdicts",
          "",
          "| Verdict | Runs | Share |",
          "|---|---:|---:|",
          "| Match | 0 | 0.00% |",
          "| Expected difference | 0 | 0.00% |",
          "| Mismatch | 0 | 0.00% |",
          "| Couldn't replay | 0 | 0.00% |",
          "",
          "## Runs that are not a Match, by reason (top 0 of 0)",
          "",
          "| Verdict | Reason | Runs | Share | First hour | Reproduce |",
          "|---|---|---:|---:|---|---|",
          "",
          "## Comparison rules",
          "",
          "| Rule | Kind | Status | Pattern | Reason | Runs hit |",
          "|---|---|---|---|---|---:|",
          "",
          "Approved rules that were never used: none",
          "",
          "## Coverage",
          "",
          "- Verdict: no verdict (only selected runs were replayed, not the full window; coverage was not measured)",
          "- Coverage was not measured in this session.",
          "",
          "",
          "## Resources",
          "",
          "| Measure | Peak | Points |",
          "|---|---:|---:|",
          "",
          "## Hours that failed",
          "",
          "None."
        )
      )
    }

    "show the first 50 reasons, the first 50 gaps and the first 20 line numbers of a file" in {
      val long = report.copy(
        groups = (1 to 60).toVector.map { number =>
          group(
            verdict = Verdict.Mismatch,
            reasonKind = ReasonKind.Difference,
            reason = s"state /field$number changed",
            runs = 1,
            share = 0.005
          )
        },
        coverage = report.coverage.copy(
          gapCount = 70,
          gaps = (1 to 70).toVector.map(line => gap(line = line, kind = "never run")),
          files = Vector(sourceFile(partlyRun = Vector.empty, neverRun = (1 to 25).toVector))
        )
      )

      val lines = markdownReport.render(long).split("\n").toVector

      lines.filter(_.startsWith("## Runs that are not a Match")) shouldBe
        Vector("## Runs that are not a Match, by reason (top 50 of 60)")
      lines.filter(_.startsWith("| Mismatch | difference:")) shouldBe (1 to 50).toVector.map { number =>
        s"| Mismatch | difference: state /field$number changed | 1 | 0.50% | 2026112500 | `$Reproduce` |"
      }
      lines.filter(_.startsWith("| `agent.pricing.PricingHandler` |")) shouldBe (1 to 50).toVector.map { line =>
        s"| `agent.pricing.PricingHandler` | Pricing.scala:$line | never run |"
      }
      lines.filter(_.startsWith("| agent/pricing/Pricing.scala |")) shouldBe Vector(
        "| agent/pricing/Pricing.scala | 40 | 38 |  | " +
          "1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20 and 5 more |"
      )
    }
  }
}

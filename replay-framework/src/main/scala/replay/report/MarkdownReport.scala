package replay.report

import com.google.inject.Inject
import com.google.inject.Singleton
import java.util.Locale
import replay.model.RuleStatus
import replay.model.Verdict

@Singleton
class MarkdownReport @Inject() () {

  private val MaxGroups = 50
  private val MaxGaps = 50
  private val MaxLineNumbers = 20

  def render(report: Report): String = {
    val verdictRows = Verdict.all.map { verdict =>
      val count = report.totals.verdicts.getOrElse(verdict.name, 0L)
      s"| ${verdict.title} | $count | ${percent(share(count = count, total = report.totals.runs))} |"
    }
    val groupRows = report.groups.take(MaxGroups).map { group =>
      s"| ${group.verdict.title} | ${group.reasonKind.name}: ${cell(group.reason)} | ${group.runs} | ${percent(group.share)} | ${group.firstHour} | `${group.reproduce}` |"
    }
    val ruleRows = report.rules.map { rule =>
      val used =
        if (rule.status == RuleStatus.Approved.name) rule.hits.toString else s"would cover ${rule.proposedHits}"
      s"| ${rule.id} | ${rule.kind} | ${rule.status} | `${rule.pattern}` | ${cell(rule.reason)} | $used |"
    }
    val failedHours = report.hours.filterNot(_.done).map(hour => s"- ${hour.hour}: ${hour.failure.getOrElse("failed")}")
    val unusedRules = report.rules.filter(rule => rule.status == RuleStatus.Approved.name && rule.hits == 0).map(_.id)

    (Vector(
      s"# Replay report: ${report.agent}",
      "",
      s"- Session: `${report.session}`",
      s"- Window: ${report.window.from} to ${report.window.to} (${report.window.hours} hours, ${report.window.fullDays} full days)",
      s"- Recorded runs: ${report.totals.runs}",
      s"- Wall time: ${report.timings.wallMs / 1000} s",
      s"- Coverage: ${report.coverage.verdict}${reasons(report.coverage.why)}",
      s"- Error share: ${percent(report.totals.errorShare)}",
      "",
      "## Verdicts",
      "",
      "| Verdict | Runs | Share |",
      "|---|---:|---:|"
    ) ++ verdictRows ++ Vector(
      "",
      s"## Runs that are not a Match, by reason (top ${math.min(MaxGroups, report.groups.size)} of ${report.groups.size})",
      "",
      "| Verdict | Reason | Runs | Share | First hour | Reproduce |",
      "|---|---|---:|---:|---|---|"
    ) ++ groupRows ++ Vector(
      "",
      "## Comparison rules",
      "",
      "| Rule | Kind | Status | Pattern | Reason | Runs hit |",
      "|---|---|---|---|---|---:|"
    ) ++ ruleRows ++ Vector(
      "",
      s"Approved rules that were never used: ${if (unusedRules.isEmpty) "none" else unusedRules.mkString(", ")}",
      "",
      "## Coverage",
      "",
      s"- Verdict: ${report.coverage.verdict}${reasons(report.coverage.why)}",
      coverageLine(report.coverage),
      ""
    ) ++ fileRows(report.coverage) ++ gapRows(report.coverage) ++ Vector(
      "",
      "## Resources",
      "",
      "| Measure | Peak | Points |",
      "|---|---:|---:|"
    ) ++ report.resources.series.map { series =>
      "| %s | %,.0f %s | %d |".formatLocal(Locale.ROOT, series.title, series.peak, series.unit, series.points.size)
    } ++ Vector(
      "",
      "## Hours that failed",
      ""
    ) ++ (if (failedHours.isEmpty) Vector("None.") else failedHours)).mkString("\n") + "\n"
  }

  private def coverageLine(coverage: ReportCoverage): String =
    if (coverage.measured)
      s"- ${coverage.coveredLines} of ${coverage.lines} lines in ${coverage.classes} classes were reached. " +
        s"${coverage.gapCount} lines have a gap (all of them are in gaps.json)."
    else "- Coverage was not measured in this session."

  // The HTML report shows the source itself. Here a file is one row of line numbers.
  private def fileRows(coverage: ReportCoverage): Vector[String] =
    if (coverage.files.isEmpty) Vector.empty
    else
      Vector("| Source file | Lines with code | Covered | Partly run | Never run |", "|---|---:|---:|---|---|") ++
        coverage.files.map { file =>
          s"| ${file.path} | ${file.lines} | ${file.coveredLines} | ${numbers(file.partlyRun)} | ${numbers(file.neverRun)} |"
        } ++ Vector("")

  private def numbers(lines: Vector[Int]): String =
    if (lines.size > MaxLineNumbers)
      s"${lines.take(MaxLineNumbers).mkString(", ")} and ${lines.size - MaxLineNumbers} more"
    else lines.mkString(", ")

  private def gapRows(coverage: ReportCoverage): Vector[String] =
    if (coverage.gaps.isEmpty) Vector.empty
    else
      Vector("| Class | Source line | Gap |", "|---|---|---|") ++ coverage.gaps.take(MaxGaps).map { gap =>
        s"| `${gap.className}` | ${gap.sourceFile}:${gap.line} | ${gap.kind} |"
      }

  private def share(count: Long, total: Long): Double = if (total > 0) count.toDouble / total else 0.0

  private def percent(value: Double): String = "%.2f%%".formatLocal(Locale.ROOT, value * 100)

  private def reasons(why: Vector[String]): String = if (why.isEmpty) "" else why.mkString(" (", "; ", ")")

  private def cell(text: String): String = text.replace("|", "\\|")
}

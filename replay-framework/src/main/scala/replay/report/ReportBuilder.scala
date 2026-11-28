package replay.report

import com.google.inject.Inject
import com.google.inject.Singleton
import java.time.Instant
import replay.adapter.ReplayAdapter
import replay.config.ReplaySettings
import replay.coverage.CoverageFacts
import replay.coverage.CoverageGap
import replay.coverage.CoverageMeasurement
import replay.coverage.CoverageVerdict
import replay.coverage.FileCoverage
import replay.coverage.SourceReader
import replay.model.GroupSummary
import replay.model.HourId
import replay.model.ReasonKind
import replay.model.UnitSummary
import replay.store.PackManifest

final case class HourOutcome(
    hour: HourId,
    summary: UnitSummary,
    manifest: Option[PackManifest],
    fromStore: Boolean
)

// Everything a report is built from.
final case class ReportInput(
    session: String,
    hours: Vector[HourId],
    outcomes: Vector[HourOutcome],
    wallMs: Long,
    coverage: Option[CoverageMeasurement],
    resources: ReportResources,
    selectedRunsOnly: Boolean
)

// Merges the summaries of all hours into one report. It only ever holds counters, bounded samples and the source
// of the code in scope (N3).
@Singleton
class ReportBuilder @Inject() (
    replayAdapter: ReplayAdapter,
    replaySettings: ReplaySettings,
    coverageVerdict: CoverageVerdict,
    sourceReader: SourceReader
) {

  private val MaxReproduceIds = 3

  def build(input: ReportInput): Report = {
    val hours = input.hours
    val outcomes = input.outcomes
    val units = outcomes.map(_.summary)
    val runs = units.map(_.runs).sum
    val groups = mergeGroups(outcomes = outcomes, totalRuns = runs)
    val errorRuns = groups.filter(group => ReasonKind.replayErrors.contains(group.reasonKind)).map(_.runs).sum
    val errorShare = if (runs > 0) errorRuns.toDouble / runs else 0.0
    val fullDays = hours.groupBy(_.date).count { case (_, sameDay) => sameDay.size == 24 }
    val coverage = coverageVerdict.decide(
      CoverageFacts(
        fullDays = fullDays,
        unfinishedHours = units.filterNot(_.done).size,
        errorShare = errorShare,
        measured = input.coverage.isDefined,
        gapLines = input.coverage.fold(0)(_.gaps.size),
        selectedRunsOnly = input.selectedRunsOnly
      )
    )
    Report(
      schemaVersion = Report.SchemaVersion,
      session = input.session,
      agent = replayAdapter.name,
      createdAt = Instant.now().toString,
      window = ReportWindow(
        from = hours.headOption.fold("")(_.key),
        to = hours.lastOption.fold("")(_.next.key),
        hours = hours.size,
        fullDays = fullDays
      ),
      totals = ReportTotals(runs = runs, verdicts = sumCounts(units.map(_.verdicts)), errorShare = errorShare),
      groups = groups,
      rules = rules(units),
      hours = outcomes.sortBy(_.hour).map(hourRow),
      coverage = ReportCoverage(
        verdict = coverage.verdict,
        why = coverage.why,
        measured = input.coverage.isDefined,
        classes = input.coverage.fold(0)(_.classes),
        lines = input.coverage.fold(0)(_.lines),
        coveredLines = input.coverage.fold(0)(_.coveredLines),
        gapCount = input.coverage.fold(0)(_.gaps.size),
        gaps = input.coverage.fold(Vector.empty[CoverageGap])(_.gaps.take(replaySettings.maxCoverageGaps)),
        files = input.coverage.fold(Vector.empty[FileCoverage])(_.files).map(sourceFile)
      ),
      resources = input.resources,
      timings = ReportTimings(
        wallMs = input.wallMs,
        syncMs = outcomes.filterNot(_.fromStore).flatMap(_.manifest).map(_.syncMs).sum,
        replayMs = units.map(_.replayMs).sum
      ),
      settings = Map(
        "warehouse.maxConcurrentQueries" -> replaySettings.maxConcurrentQueries.toString,
        "sync.batchSize" -> replaySettings.batchSize.toString,
        "workers" -> replaySettings.workers.toString,
        "jvm.heapMb" -> replaySettings.heapMb.toString,
        "runTimeLimitMs" -> replaySettings.runTimeLimitMs.toString,
        "store.retain" -> (if (replaySettings.retainPacks) "window" else "none"),
        "source.kind" -> replaySettings.sourceKind
      )
    )
  }

  private def mergeGroups(outcomes: Vector[HourOutcome], totalRuns: Long): Vector[ReportGroup] = {
    val byKey =
      outcomes.sortBy(_.hour).flatMap(outcome => outcome.summary.groups.map(group => outcome.hour -> group)).groupBy(
        _._2.key
      )
    byKey.values.toVector.map { sameReason =>
      val first: GroupSummary = sameReason.head._2
      val examples = sameReason.flatMap(_._2.examples).take(replaySettings.maxRunIdsPerGroup)
      val groupRuns = sameReason.map(_._2.runs).sum
      ReportGroup(
        verdict = first.verdict,
        reasonKind = first.reasonKind,
        reason = first.reason,
        runs = groupRuns,
        share = if (totalRuns > 0) groupRuns.toDouble / totalRuns else 0.0,
        firstHour = sameReason.map(_._1).min.key,
        lastHour = sameReason.map(_._1).max.key,
        examples = examples,
        differences = sameReason.map(_._2.differences).find(_.nonEmpty).getOrElse(Vector.empty),
        reproduce = examples.headOption.fold("") { example =>
          val runIds = examples.filter(_.hour == example.hour).take(MaxReproduceIds).map(_.runId).mkString(",")
          s"./gradlew replayRun -Preplay.agent=${replayAdapter.name} -Preplay.hour=${example.hour} -Preplay.runIds=$runIds"
        }
      )
    }.sortBy(group => (-group.runs, group.reason))
  }

  private def rules(units: Vector[UnitSummary]): Vector[ReportRule] = {
    val hits = sumCounts(units.map(_.ruleHits))
    val proposedHits = sumCounts(units.map(_.proposedRuleHits))
    replayAdapter.comparisonRules.toVector.map { rule =>
      ReportRule(
        id = rule.id,
        pattern = rule.pattern,
        kind = rule.kind.name,
        status = rule.status.name,
        reason = rule.reason,
        hits = hits.getOrElse(rule.id, 0L),
        proposedHits = proposedHits.getOrElse(rule.id, 0L)
      )
    }
  }

  private def sourceFile(file: FileCoverage): ReportSourceFile =
    ReportSourceFile(
      path = (file.packageName.split('.').filter(_.nonEmpty) :+ file.sourceFile).mkString("/"),
      lines = file.lines,
      coveredLines = file.covered.size,
      covered = file.covered,
      partlyRun = file.partlyRun,
      neverRun = file.neverRun,
      source = sourceReader.read(packageName = file.packageName, sourceFile = file.sourceFile)
    )

  private def hourRow(outcome: HourOutcome): ReportHour =
    ReportHour(
      hour = outcome.hour.key,
      done = outcome.summary.done,
      failure = outcome.summary.failure,
      runs = outcome.summary.runs,
      verdicts = outcome.summary.verdicts,
      syncMs = outcome.manifest.filterNot(_ => outcome.fromStore).fold(0L)(_.syncMs),
      replayMs = outcome.summary.replayMs,
      rawBytes = outcome.manifest.fold(0L)(_.rawBytes),
      packBytes = outcome.manifest.fold(0L)(_.packBytes),
      queries = outcome.manifest.fold(0L)(_.queries),
      peakHeapMb = outcome.summary.peakHeapMb
    )

  private def sumCounts(counts: Vector[Map[String, Long]]): Map[String, Long] =
    counts.flatten.groupMapReduce(_._1)(_._2)(_ + _)
}

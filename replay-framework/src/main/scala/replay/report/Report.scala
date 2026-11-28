package replay.report

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec
import replay.coverage.CoverageGap
import replay.model.Difference
import replay.model.ReasonKind
import replay.model.RunRef
import replay.model.RunResult.differenceCodec
import replay.model.UnitSummary.runRefCodec
import replay.model.Verdict

final case class ReportWindow(
    from: String,
    to: String,
    hours: Int,
    fullDays: Int
)

final case class ReportTotals(
    runs: Long,
    verdicts: Map[String, Long],
    errorShare: Double
)

final case class ReportGroup(
    verdict: Verdict,
    reasonKind: ReasonKind,
    reason: String,
    runs: Long,
    share: Double,
    firstHour: String,
    lastHour: String,
    examples: Vector[RunRef],
    differences: Vector[Difference],
    reproduce: String
)

final case class ReportRule(
    id: String,
    pattern: String,
    kind: String,
    status: String,
    reason: String,
    hits: Long,
    proposedHits: Long
)

final case class ReportHour(
    hour: String,
    done: Boolean,
    failure: Option[String],
    runs: Long,
    verdicts: Map[String, Long],
    syncMs: Long,
    replayMs: Long,
    rawBytes: Long,
    packBytes: Long,
    queries: Long,
    peakHeapMb: Long
)

// One source file of the coverage scope, with the numbers of its lines by what the replayed runs did with them.
// `source` is the text of the file. It is empty when the file is not under replay.coverage.sourceRoots.
final case class ReportSourceFile(
    path: String,
    lines: Int,
    coveredLines: Int,
    covered: Vector[Int],
    partlyRun: Vector[Int],
    neverRun: Vector[Int],
    source: Vector[String]
)

// `gaps` holds at most report.maxCoverageGaps entries. gaps.json next to the report holds all `gapCount` of them.
final case class ReportCoverage(
    verdict: String,
    why: Vector[String],
    measured: Boolean,
    classes: Int,
    lines: Int,
    coveredLines: Int,
    gapCount: Int,
    gaps: Vector[CoverageGap],
    files: Vector[ReportSourceFile]
)

final case class ResourcePoint(
    t: Double,
    v: Double
)

// One measure over the time of the session. `t` is seconds since the first sample.
final case class ResourceSeries(
    key: String,
    title: String,
    unit: String,
    peak: Double,
    gapSeconds: Double,
    points: Vector[ResourcePoint]
)

final case class ReportResources(series: Vector[ResourceSeries])

final case class ReportTimings(
    wallMs: Long,
    syncMs: Long,
    replayMs: Long
)

// The machine-readable report (R8). Markdown and HTML render this same model, so the three can never disagree.
final case class Report(
    schemaVersion: Int,
    session: String,
    agent: String,
    createdAt: String,
    window: ReportWindow,
    totals: ReportTotals,
    groups: Vector[ReportGroup],
    rules: Vector[ReportRule],
    hours: Vector[ReportHour],
    coverage: ReportCoverage,
    resources: ReportResources,
    timings: ReportTimings,
    settings: Map[String, String]
)

object Report {
  val SchemaVersion = 3

  implicit val windowCodec: Codec[ReportWindow] = deriveCodec
  implicit val totalsCodec: Codec[ReportTotals] = deriveCodec
  implicit val groupCodec: Codec[ReportGroup] = deriveCodec
  implicit val ruleCodec: Codec[ReportRule] = deriveCodec
  implicit val hourCodec: Codec[ReportHour] = deriveCodec
  implicit val sourceFileCodec: Codec[ReportSourceFile] = deriveCodec
  implicit val coverageCodec: Codec[ReportCoverage] = deriveCodec
  implicit val pointCodec: Codec[ResourcePoint] = deriveCodec
  implicit val seriesCodec: Codec[ResourceSeries] = deriveCodec
  implicit val resourcesCodec: Codec[ReportResources] = deriveCodec
  implicit val timingsCodec: Codec[ReportTimings] = deriveCodec
  implicit val codec: Codec[Report] = deriveCodec
}

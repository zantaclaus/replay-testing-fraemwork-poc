package replay.app.run

import io.circe.CursorOp
import io.circe.Decoder
import io.circe.generic.semiauto.deriveDecoder
import io.circe.parser
import replay.app.model.VerdictCounts

// One difference between the recording and the replay of a run. `recorded` and `replayed` are safe to show:
// the framework writes a value only for a field on the allowlist of the adapter, and a type like string(20) for
// every other field. `ruleId` names the approved rule that covers the difference.
final case class ReportDifference(
    scope: String,
    path: String,
    kind: String,
    recorded: Option[String],
    replayed: Option[String],
    ruleId: Option[String]
)

// The runs that share a verdict and a reason. `differences` are those of the first run of the group.
// `runIds` are the ids that the framework kept: not more than its setting replay.report.maxRunIdsPerGroup.
final case class ReportGroup(
    verdict: String,
    reasonKind: String,
    reason: String,
    runs: Long,
    firstHour: String,
    lastHour: String,
    differences: Vector[ReportDifference],
    runIds: Vector[String]
)

// A rule of the comparison. `hits` counts the runs that an approved rule covered, `proposedHits` the runs that
// a rule would cover once it is approved.
final case class ReportRule(
    id: String,
    pattern: String,
    kind: String,
    status: String,
    reason: String,
    hits: Long,
    proposedHits: Long
)

// One hour of the time range. An hour that failed as a whole is not `done` and says why in `failure`.
final case class ReportHour(
    hour: String,
    done: Boolean,
    failure: Option[String],
    counts: VerdictCounts,
    syncMs: Long,
    replayMs: Long,
    rawBytes: Long,
    packBytes: Long,
    peakHeapMb: Long
)

// A line with code that the replayed runs never ran, or ran only in part.
final case class ReportGap(
    className: String,
    sourceFile: String,
    line: Int,
    kind: String
)

// One source file of the coverage scope, with the numbers of its lines by what the replayed runs did with them.
// `source` is the text of the file, line by line. It is empty when the framework did not find the file.
final case class ReportSourceFile(
    path: String,
    covered: Vector[Int],
    partlyRun: Vector[Int],
    neverRun: Vector[Int],
    source: Vector[String]
)

// `gaps` holds the first gaps only, `gapCount` counts them all.
final case class ReportCoverage(
    verdict: String,
    why: Vector[String],
    measured: Boolean,
    classes: Int,
    lines: Int,
    coveredLines: Int,
    gapCount: Int,
    gaps: Vector[ReportGap],
    files: Vector[ReportSourceFile]
)

// `t` is seconds since the first sample.
final case class ReportPoint(
    t: Double,
    v: Double
)

// One measure over the time of the replay step, like the memory of all JVMs. Two points that are more than
// `gapSeconds` apart have missing samples between them: a chart breaks its line there.
final case class ReportSeries(
    key: String,
    title: String,
    unit: String,
    peak: Double,
    gapSeconds: Double,
    points: Vector[ReportPoint]
)

final case class ReportTimings(
    wallMs: Long,
    syncMs: Long,
    replayMs: Long
)

// The report of the framework, as far as the pages show it. It holds counts, hour keys, the words of the framework,
// the differences as the framework printed them, run ids and the source of the code in scope.
final case class FrameworkReport(
    totals: VerdictCounts,
    groups: Vector[ReportGroup],
    rules: Vector[ReportRule],
    hours: Vector[ReportHour],
    coverage: ReportCoverage,
    resources: Vector[ReportSeries],
    timings: ReportTimings,
    settings: Map[String, String]
)

object FrameworkReport {
  // The version of replay.report.Report in the framework that the App reads.
  val SchemaVersion = 3

  // Reads report.json. Left says why the App cannot read it, as the end of the sentence "The report ...".
  // It names a place in the file, never a value of it.
  def parse(text: String): Either[String, FrameworkReport] =
    parser.parse(text).left.map(_ => "is not JSON").flatMap { json =>
      json.hcursor.get[Int]("schemaVersion") match {
        case Right(SchemaVersion) =>
          // The file is a JSON object here, so a failure always names the field where the shape differs.
          json.as[Wire].map(_.toReport).left.map(failure =>
            s"has another shape at ${CursorOp.opsToPath(failure.history)}"
          )
        case Right(other) => Left(s"has the schema version $other, and the App reads version $SchemaVersion")
        case Left(_) => Left("names no schema version")
      }
    }

  // The shapes of the framework where they differ from what the App keeps. The framework writes more fields.
  private final case class WireTotals(runs: Long, verdicts: Map[String, Long])

  private final case class WireRunRef(runId: String)

  private final case class WireGroup(
      verdict: String,
      reasonKind: String,
      reason: String,
      runs: Long,
      firstHour: String,
      lastHour: String,
      examples: Vector[WireRunRef],
      differences: Vector[ReportDifference]
  )

  private final case class WireHour(
      hour: String,
      done: Boolean,
      failure: Option[String],
      runs: Long,
      verdicts: Map[String, Long],
      syncMs: Long,
      replayMs: Long,
      rawBytes: Long,
      packBytes: Long,
      peakHeapMb: Long
  )

  private final case class WireResources(series: Vector[ReportSeries])

  private final case class Wire(
      totals: WireTotals,
      groups: Vector[WireGroup],
      rules: Vector[ReportRule],
      hours: Vector[WireHour],
      coverage: ReportCoverage,
      resources: WireResources,
      timings: ReportTimings,
      settings: Map[String, String]
  ) {
    def toReport: FrameworkReport =
      FrameworkReport(
        totals = VerdictCounts.of(runs = totals.runs, verdicts = totals.verdicts),
        groups = groups.map { group =>
          ReportGroup(
            verdict = group.verdict,
            reasonKind = group.reasonKind,
            reason = group.reason,
            runs = group.runs,
            firstHour = group.firstHour,
            lastHour = group.lastHour,
            differences = group.differences,
            runIds = group.examples.map(_.runId)
          )
        },
        rules = rules,
        hours = hours.map { hour =>
          ReportHour(
            hour = hour.hour,
            done = hour.done,
            failure = hour.failure,
            counts = VerdictCounts.of(runs = hour.runs, verdicts = hour.verdicts),
            syncMs = hour.syncMs,
            replayMs = hour.replayMs,
            rawBytes = hour.rawBytes,
            packBytes = hour.packBytes,
            peakHeapMb = hour.peakHeapMb
          )
        },
        coverage = coverage,
        resources = resources.series,
        timings = timings,
        settings = settings
      )
  }

  private implicit val differenceDecoder: Decoder[ReportDifference] = deriveDecoder
  private implicit val ruleDecoder: Decoder[ReportRule] = deriveDecoder
  private implicit val gapDecoder: Decoder[ReportGap] = deriveDecoder
  private implicit val sourceFileDecoder: Decoder[ReportSourceFile] = deriveDecoder
  private implicit val coverageDecoder: Decoder[ReportCoverage] = deriveDecoder
  private implicit val pointDecoder: Decoder[ReportPoint] = deriveDecoder
  private implicit val seriesDecoder: Decoder[ReportSeries] = deriveDecoder
  private implicit val timingsDecoder: Decoder[ReportTimings] = deriveDecoder
  private implicit val totalsDecoder: Decoder[WireTotals] = deriveDecoder
  private implicit val runRefDecoder: Decoder[WireRunRef] = deriveDecoder
  private implicit val groupDecoder: Decoder[WireGroup] = deriveDecoder
  private implicit val hourDecoder: Decoder[WireHour] = deriveDecoder
  private implicit val resourcesDecoder: Decoder[WireResources] = deriveDecoder
  private implicit val wireDecoder: Decoder[Wire] = deriveDecoder
}

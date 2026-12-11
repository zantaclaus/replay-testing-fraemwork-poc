package replay.app.http

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import replay.app.config.AppConfig
import replay.app.image.Image
import replay.app.model.ImageRef
import replay.app.model.Replay
import replay.app.model.ReplayWindow
import replay.app.model.VerdictCounts
import replay.app.run.FrameworkReport
import replay.app.run.ReportCoverage
import replay.app.run.ReportGroup
import replay.app.service.HoursSoFar
import replay.app.service.ReplayProgress
import replay.app.service.ReplayStatus
import sttp.tapir.Schema

// The JSON of the API. The pages hold the same shapes in replay-app/frontend/src/api.ts.

final case class ErrorView(message: String)

// The user of the pages. The demo has no login yet: the name comes from the setting replayApp.user.name.
final case class UserView(name: String)

// What the pages must know about the App: the zone of a time range, how long a range can be, and who uses them.
final case class SettingsView(
    zone: String,
    maxHours: Int,
    user: UserView
)

final case class ImageView(
    reference: String,
    repository: String,
    tag: String,
    digest: String,
    pushedAt: String
)

final case class HandlersView(
    image: String,
    digest: String,
    handlers: Vector[String]
)

// `from` and `to` are times in the production zone, like 2026-12-01T00:00. `to` is the hour after the last one.
final case class StartReplayRequest(
    image: String,
    handler: String,
    from: String,
    to: String
)

final case class ImageRefView(
    repository: String,
    tag: String,
    digest: String
)

// The count of each verdict of the framework: Match, Expected difference, Mismatch, Couldn't replay.
final case class CountsView(
    runs: Long,
    `match`: Long,
    expected: Long,
    mismatch: Long,
    couldnt: Long
)

// How far a running replay is, in hours. While it pulls, `of` is the count of the hours that were missing.
// While it replays, `of` is the count of all hours of the time range.
final case class HoursSoFarView(
    done: Int,
    of: Int
)

// `hoursSoFar` is set while the replay runs. `startedBy` is missing for a replay from before the App kept the name.
final case class ReplayView(
    id: String,
    handler: String,
    image: ImageRefView,
    from: String,
    to: String,
    zone: String,
    hours: Int,
    state: String,
    hoursSoFar: Option[HoursSoFarView],
    failure: Option[String],
    startedBy: Option[String],
    createdAt: String,
    startedAt: Option[String],
    finishedAt: Option[String],
    totals: Option[CountsView]
)

final case class ProgressView(
    hoursTotal: Int,
    hoursPulled: Int,
    hoursReplayed: Int,
    runsToReplay: Option[Long],
    runsReplayed: Long,
    soFar: CountsView
)

// One difference of the first run of a group. `recorded` and `replayed` are what the framework printed:
// a value for a field on the allowlist of the adapter, and a type like string(20) for every other field.
final case class DifferenceView(
    scope: String,
    path: String,
    kind: String,
    recorded: Option[String],
    replayed: Option[String],
    ruleId: Option[String]
)

// The runs that share a verdict and a reason. `firstHour` and `lastHour` are hours like 2026120100.
final case class GroupView(
    verdict: String,
    reasonKind: String,
    reason: String,
    runs: Long,
    firstHour: String,
    lastHour: String,
    differences: Vector[DifferenceView],
    runIds: Vector[String]
)

final case class RuleView(
    id: String,
    kind: String,
    status: String,
    pattern: String,
    reason: String,
    hits: Long,
    proposedHits: Long
)

// One hour of the time range. `syncMs` is the time of its pull, when the hour was pulled for this replay.
final case class HourView(
    hour: String,
    done: Boolean,
    failure: Option[String],
    counts: CountsView,
    syncMs: Long,
    replayMs: Long,
    rawBytes: Long,
    packBytes: Long,
    peakHeapMb: Long
)

final case class GapView(
    className: String,
    sourceFile: String,
    line: Int,
    kind: String
)

final case class SourceFileView(
    path: String,
    covered: Vector[Int],
    partlyRun: Vector[Int],
    neverRun: Vector[Int],
    source: Vector[String]
)

final case class CoverageView(
    verdict: String,
    why: Vector[String],
    measured: Boolean,
    classes: Int,
    lines: Int,
    coveredLines: Int,
    gapCount: Int,
    gaps: Vector[GapView],
    files: Vector[SourceFileView]
)

final case class PointView(
    t: Double,
    v: Double
)

// Two points that are more than `gapSeconds` apart have missing samples between them.
final case class SeriesView(
    key: String,
    title: String,
    unit: String,
    peak: Double,
    gapSeconds: Double,
    points: Vector[PointView]
)

final case class TimingsView(
    wallMs: Long,
    syncMs: Long,
    replayMs: Long
)

// The report of a replay that is done. `page` is where the same report is served as the page of the framework.
final case class ReportView(
    totals: CountsView,
    groups: Vector[GroupView],
    rules: Vector[RuleView],
    hours: Vector[HourView],
    coverage: CoverageView,
    resources: Vector[SeriesView],
    timings: TimingsView,
    settings: Map[String, String],
    page: String
)

// Where a waiting replay stands. `position` 1 is the next replay to start. `busy` of the `workers` run a replay now.
final case class QueueView(
    position: Int,
    workers: Int,
    busy: Int
)

// What the page of one replay asks for every few seconds. `queue` is set while the replay waits and
// `progress` while it runs. `failedPartWay` is set once it has failed: false when it stopped before the first run,
// true when it stopped after the replay of an hour had started. A replay that is done has a report of its own.
final case class ReplayStatusView(
    replay: ReplayView,
    queue: Option[QueueView],
    progress: Option[ProgressView],
    failedPartWay: Option[Boolean]
)

object Views {
  implicit val errorCodec: Codec[ErrorView] = deriveCodec
  implicit val userCodec: Codec[UserView] = deriveCodec
  implicit val settingsCodec: Codec[SettingsView] = deriveCodec
  implicit val imageCodec: Codec[ImageView] = deriveCodec
  implicit val handlersCodec: Codec[HandlersView] = deriveCodec
  implicit val startReplayCodec: Codec[StartReplayRequest] = deriveCodec
  implicit val imageRefCodec: Codec[ImageRefView] = deriveCodec
  implicit val countsCodec: Codec[CountsView] = deriveCodec
  implicit val hoursSoFarCodec: Codec[HoursSoFarView] = deriveCodec
  implicit val replayCodec: Codec[ReplayView] = deriveCodec
  implicit val queueCodec: Codec[QueueView] = deriveCodec
  implicit val progressCodec: Codec[ProgressView] = deriveCodec
  implicit val statusCodec: Codec[ReplayStatusView] = deriveCodec
  implicit val differenceCodec: Codec[DifferenceView] = deriveCodec
  implicit val groupCodec: Codec[GroupView] = deriveCodec
  implicit val ruleCodec: Codec[RuleView] = deriveCodec
  implicit val hourCodec: Codec[HourView] = deriveCodec
  implicit val gapCodec: Codec[GapView] = deriveCodec
  implicit val sourceFileCodec: Codec[SourceFileView] = deriveCodec
  implicit val coverageCodec: Codec[CoverageView] = deriveCodec
  implicit val pointCodec: Codec[PointView] = deriveCodec
  implicit val seriesCodec: Codec[SeriesView] = deriveCodec
  implicit val timingsCodec: Codec[TimingsView] = deriveCodec
  implicit val reportCodec: Codec[ReportView] = deriveCodec

  // The shape of an error is needed outside the endpoint descriptions too, so it is spelled out here.
  implicit val errorSchema: Schema[ErrorView] = Schema.derived

  private val WindowTime = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm", Locale.ROOT)

  def settings(config: AppConfig): SettingsView =
    SettingsView(
      zone = config.productionZone.getId,
      maxHours = ReplayWindow.MaxHours,
      user = UserView(name = config.userName)
    )

  def image(image: Image): ImageView =
    ImageView(
      reference = image.ref.reference,
      repository = image.ref.repository,
      tag = image.ref.tag,
      digest = image.ref.digest,
      pushedAt = instant(image.pushedAt)
    )

  def handlers(image: Image, names: Vector[String]): HandlersView =
    HandlersView(image = image.ref.reference, digest = image.ref.digest, handlers = names)

  def replay(replay: Replay, hoursSoFar: Option[HoursSoFar], zone: ZoneId): ReplayView =
    ReplayView(
      id = replay.id,
      handler = replay.handler,
      image = imageRef(replay.image),
      from = windowTime(replay.window.from),
      to = windowTime(replay.window.to),
      zone = zone.getId,
      hours = replay.window.hourCount,
      state = replay.state.name,
      hoursSoFar = hoursSoFar.map(hours => HoursSoFarView(done = hours.done, of = hours.of)),
      failure = replay.failure,
      startedBy = replay.startedBy,
      createdAt = instant(replay.createdAt),
      startedAt = replay.startedAt.map(instant),
      finishedAt = replay.finishedAt.map(instant),
      totals = replay.totals.map(counts)
    )

  def status(status: ReplayStatus, zone: ZoneId): ReplayStatusView =
    ReplayStatusView(
      replay = replay(replay = status.replay, hoursSoFar = status.hoursSoFar, zone = zone),
      queue =
        status.queue.map(place => QueueView(position = place.position, workers = place.workers, busy = place.busy)),
      progress = status.progress.map(progress),
      failedPartWay = status.failedPartWay
    )

  def report(report: FrameworkReport, id: String): ReportView =
    ReportView(
      totals = counts(report.totals),
      groups = report.groups.map(group),
      rules = report.rules.map { rule =>
        RuleView(
          id = rule.id,
          kind = rule.kind,
          status = rule.status,
          pattern = rule.pattern,
          reason = rule.reason,
          hits = rule.hits,
          proposedHits = rule.proposedHits
        )
      },
      hours = report.hours.map { hour =>
        HourView(
          hour = hour.hour,
          done = hour.done,
          failure = hour.failure,
          counts = counts(hour.counts),
          syncMs = hour.syncMs,
          replayMs = hour.replayMs,
          rawBytes = hour.rawBytes,
          packBytes = hour.packBytes,
          peakHeapMb = hour.peakHeapMb
        )
      },
      coverage = coverage(report.coverage),
      resources = report.resources.map { series =>
        SeriesView(
          key = series.key,
          title = series.title,
          unit = series.unit,
          peak = series.peak,
          gapSeconds = series.gapSeconds,
          points = series.points.map(point => PointView(t = point.t, v = point.v))
        )
      },
      timings = TimingsView(
        wallMs = report.timings.wallMs,
        syncMs = report.timings.syncMs,
        replayMs = report.timings.replayMs
      ),
      settings = report.settings,
      page = reportPagePath(id)
    )

  // Where the page that the framework wrote for a replay is served.
  def reportPagePath(id: String): String = s"/api/replays/$id/report.html"

  private def imageRef(ref: ImageRef): ImageRefView =
    ImageRefView(repository = ref.repository, tag = ref.tag, digest = ref.digest)

  private def counts(counts: VerdictCounts): CountsView =
    CountsView(
      runs = counts.runs,
      `match` = counts.matched,
      expected = counts.expected,
      mismatch = counts.mismatch,
      couldnt = counts.couldnt
    )

  private def progress(progress: ReplayProgress): ProgressView =
    ProgressView(
      hoursTotal = progress.hoursTotal,
      hoursPulled = progress.hoursPulled,
      hoursReplayed = progress.hoursReplayed,
      runsToReplay = progress.runsToReplay,
      runsReplayed = progress.runsReplayed,
      soFar = counts(progress.soFar)
    )

  private def group(group: ReportGroup): GroupView =
    GroupView(
      verdict = group.verdict,
      reasonKind = group.reasonKind,
      reason = group.reason,
      runs = group.runs,
      firstHour = group.firstHour,
      lastHour = group.lastHour,
      differences = group.differences.map { difference =>
        DifferenceView(
          scope = difference.scope,
          path = difference.path,
          kind = difference.kind,
          recorded = difference.recorded,
          replayed = difference.replayed,
          ruleId = difference.ruleId
        )
      },
      runIds = group.runIds
    )

  private def coverage(coverage: ReportCoverage): CoverageView =
    CoverageView(
      verdict = coverage.verdict,
      why = coverage.why,
      measured = coverage.measured,
      classes = coverage.classes,
      lines = coverage.lines,
      coveredLines = coverage.coveredLines,
      gapCount = coverage.gapCount,
      gaps = coverage.gaps.map { gap =>
        GapView(className = gap.className, sourceFile = gap.sourceFile, line = gap.line, kind = gap.kind)
      },
      files = coverage.files.map { file =>
        SourceFileView(
          path = file.path,
          covered = file.covered,
          partlyRun = file.partlyRun,
          neverRun = file.neverRun,
          source = file.source
        )
      }
    )

  private def windowTime(time: LocalDateTime): String = time.format(WindowTime)

  // An instant in UTC, like 2026-12-10T16:48:14Z. The page shows it in the time zone of its reader.
  private def instant(instant: Instant): String = instant.truncatedTo(ChronoUnit.SECONDS).toString
}

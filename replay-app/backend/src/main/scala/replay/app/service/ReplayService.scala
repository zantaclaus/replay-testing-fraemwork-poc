package replay.app.service

import java.nio.file.Path
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap
import replay.app.config.AppConfig
import replay.app.db.ReplayRepository
import replay.app.image.HandlerLister
import replay.app.image.Image
import replay.app.image.ImageCatalog
import replay.app.model.Replay
import replay.app.model.ReplayState
import replay.app.model.ReplayWindow
import replay.app.model.VerdictCounts
import replay.app.run.FrameworkFiles
import replay.app.run.FrameworkReport
import replay.app.run.HourProgress
import replay.app.run.ReplayQueue
import replay.app.run.ReportProblem

// Why the App cannot do what was asked. The HTTP layer turns each kind into a status code.
sealed abstract class ServiceFailure {
  def message: String
}

object ServiceFailure {
  final case class NotFound(message: String) extends ServiceFailure
  final case class Invalid(message: String) extends ServiceFailure
  final case class Broken(message: String) extends ServiceFailure
}

// How far a replay is while it runs. The runs to replay are known once every hour is pulled.
final case class ReplayProgress(
    hoursTotal: Int,
    hoursPulled: Int,
    hoursReplayed: Int,
    runsToReplay: Option[Long],
    runsReplayed: Long,
    soFar: VerdictCounts
)

// How far a running replay is, in hours. While it pulls, only the hours that were missing count.
// While it replays, every hour of the time range counts.
final case class HoursSoFar(
    done: Int,
    of: Int
)

// One row of the list of replays. `hoursSoFar` is set while the replay runs.
final case class ReplayRow(
    replay: Replay,
    hoursSoFar: Option[HoursSoFar]
)

// Where a waiting replay stands. `position` 1 is the next replay to start. `busy` of the `workers` run a replay now.
final case class QueuePlace(
    position: Int,
    workers: Int,
    busy: Int
)

// What the page of one replay shows until the replay has a report. `queue` is set while the replay waits,
// `hoursSoFar` and `progress` while it runs. `failedPartWay` is set once it has failed: whether it stopped
// after the framework had started to replay an hour. Before that, no run was replayed.
final case class ReplayStatus(
    replay: Replay,
    hoursSoFar: Option[HoursSoFar],
    queue: Option[QueuePlace],
    progress: Option[ReplayProgress],
    failedPartWay: Option[Boolean]
)

// What a user can do with the App: look at the images, start a replay, follow it, read its report.
final class ReplayService(
    config: AppConfig,
    repository: ReplayRepository,
    imageCatalog: ImageCatalog,
    handlerLister: HandlerLister,
    enqueue: String => Unit,
    frameworkFiles: FrameworkFiles,
    clock: Clock
) {

  import ServiceFailure._

  private val random = new SecureRandom()

  // The session of the framework that replays for a replay of the App. It is looked up once.
  private val sessions = new ConcurrentHashMap[String, String]()

  // Whether a failed replay stopped part way. A failed replay does not change any more, so it is looked up once.
  private val stoppedPartWay = new ConcurrentHashMap[String, java.lang.Boolean]()

  def images(): Vector[Image] = imageCatalog.list()

  // The task handlers of an image: the adapters that the App finds on the jars of the image.
  def handlers(reference: String): Either[ServiceFailure, (Image, Vector[String])] =
    for {
      image <- imageCatalog.find(reference).toRight[ServiceFailure](NotFound(s"There is no image '$reference'."))
      names <- handlerLister.handlers(image.ref).left.map[ServiceFailure] { problem =>
        Broken(s"The task handlers of the image $reference cannot be listed: $problem")
      }
    } yield image -> names

  // Saves the replay and puts it into the queue. The answer has its id: the page of the replay is found by it.
  def start(image: String, handler: String, from: String, to: String): Either[ServiceFailure, Replay] =
    for {
      found <- handlers(image).left.map {
        case NotFound(message) => Invalid(message)
        case other => other
      }
      (picked, names) = found
      _ <- Either.cond(
        names.contains(handler),
        (),
        Invalid(s"The image $image has no task handler '$handler'.")
      )
      window <- ReplayWindow
        .parse(from = from, to = to, now = LocalDateTime.now(clock.withZone(config.productionZone)))
        .left
        .map[ServiceFailure](Invalid(_))
    } yield {
      val replay = Replay(
        id = newId(),
        image = picked.ref,
        handler = handler,
        window = window,
        state = ReplayState.Queued,
        failure = None,
        startedBy = Some(config.userName),
        createdAt = clock.instant(),
        startedAt = None,
        finishedAt = None,
        hoursPresent = None,
        totals = None
      )
      repository.insert(replay)
      enqueue(replay.id)
      replay
    }

  // The newest replays first. Only one replay runs at a time, so the files of the framework are read for one row.
  def list(): Vector[ReplayRow] =
    repository.newest(ReplayService.ListLimit).map { replay =>
      ReplayRow(replay = replay, hoursSoFar = runningProgress(replay).flatMap(hoursSoFar(replay, _)))
    }

  def status(id: String): Either[ServiceFailure, ReplayStatus] =
    find(id).map { replay =>
      val running = runningProgress(replay)
      ReplayStatus(
        replay = replay,
        hoursSoFar = running.flatMap(hoursSoFar(replay, _)),
        queue = Some(replay).filter(_.state == ReplayState.Queued).map(place),
        progress = running,
        failedPartWay = Some(replay).filter(_.state == ReplayState.Failed).map(partWay)
      )
    }

  // The report of a replay that is done. Only such a replay has one: a replay that failed part way has none.
  def report(id: String): Either[ServiceFailure, FrameworkReport] =
    find(id).flatMap { replay =>
      replay.state match {
        case ReplayState.Done =>
          frameworkFiles
            .report(config.reportRoot(replay.id))
            .left
            .map[ServiceFailure] {
              case ReportProblem.Missing => NotFound(s"The report of the replay $id is not on the server any more.")
              case ReportProblem.Unreadable(why) =>
                Broken(s"The App cannot read the report of the replay $id. The report $why.")
            }
            .map(found => withPulls(replay = replay, report = found))
        case ReplayState.Failed => Left(NotFound(s"The replay $id failed, so it has no report."))
        case _ => Left(NotFound(s"The replay $id has no report yet."))
      }
    }

  // The report as a page of its own: the one that the framework wrote for this replay.
  def reportPage(id: String): Either[ServiceFailure, Path] =
    find(id).flatMap { replay =>
      frameworkFiles.reportPage(config.reportRoot(replay.id))
        .toRight(NotFound(s"The replay $id has no report yet."))
    }

  private def find(id: String): Either[ServiceFailure, Replay] =
    Some(id).filter(ReplayService.IdPattern.matches(_)).flatMap(repository.find)
      .toRight(NotFound(s"There is no replay '$id'."))

  // The first of the replays that wait has position 1, also while another replay still runs.
  private def place(replay: Replay): QueuePlace = {
    val ahead = repository.ahead(replay)
    QueuePlace(position = ahead.waiting + 1, workers = ReplayQueue.Workers, busy = ahead.running)
  }

  // The pull step and the checks of the framework come before the first run. A replay that failed there has no
  // session of the framework, or a session that started no hour.
  private def partWay(replay: Replay): Boolean =
    stoppedPartWay.computeIfAbsent(
      replay.id,
      _ =>
        session(replay).exists(found =>
          frameworkFiles.replayStarted(session = found, hourKeys = replay.window.hourKeys)
        )
    )

  // The App pulls the missing hours in a step of its own, before the framework replays. The framework then finds
  // every hour in its store, so its report counts no time for the pull. The store knows the time: each hour there
  // says how long its pull took and when it ended. An hour whose pull ended while this replay ran was pulled for it.
  private def withPulls(replay: Replay, report: FrameworkReport): FrameworkReport = {
    val pulled = frameworkFiles.pulled(handler = replay.handler, hourKeys = report.hours.map(_.hour))
    val hours = report.hours.map { hour =>
      val ownPull = pulled.get(hour.hour).filter(_.createdAt.exists(during(replay, _))).flatMap(_.syncMs)
      if (hour.syncMs == 0) hour.copy(syncMs = ownPull.getOrElse(0L)) else hour
    }
    report.copy(hours = hours, timings = report.timings.copy(syncMs = hours.map(_.syncMs).sum))
  }

  private def during(replay: Replay, at: Instant): Boolean =
    replay.startedAt.exists(!at.isBefore(_)) && replay.finishedAt.forall(!at.isAfter(_))

  // A replay that waits or has ended has no progress.
  private def runningProgress(replay: Replay): Option[ReplayProgress] =
    Some(replay).filter(_.state.running).map(progress)

  private def progress(replay: Replay): ReplayProgress = {
    val hourKeys = replay.window.hourKeys
    val pulled = frameworkFiles.pulledRuns(handler = replay.handler, hourKeys = hourKeys)
    val hours =
      if (replay.state == ReplayState.Replaying)
        session(replay).fold(Vector.empty[HourProgress])(found =>
          frameworkFiles.hours(session = found, hourKeys = hourKeys)
        )
      else Vector.empty
    ReplayProgress(
      hoursTotal = hourKeys.size,
      hoursPulled = pulled.size,
      hoursReplayed = hours.count(_.ended),
      runsToReplay = Some(pulled.values.sum).filter(_ => pulled.size == hourKeys.size),
      runsReplayed = hours.map(_.runsReplayed).sum,
      soFar = hours.map(_.counts).foldLeft(VerdictCounts.empty)(_.plus(_))
    )
  }

  private def hoursSoFar(replay: Replay, progress: ReplayProgress): Option[HoursSoFar] = {
    val present = replay.hoursPresent.getOrElse(0).min(progress.hoursTotal)
    val missing = progress.hoursTotal - present
    replay.state match {
      // With no missing hour there is nothing to count: the pull step ends in a moment.
      case ReplayState.Pulling if missing > 0 =>
        Some(HoursSoFar(done = (progress.hoursPulled - present).max(0).min(missing), of = missing))
      case ReplayState.Replaying =>
        Some(HoursSoFar(done = progress.hoursReplayed, of = progress.hoursTotal))
      case _ => None
    }
  }

  private def session(replay: Replay): Option[String] =
    Option(sessions.get(replay.id)).orElse {
      val found = frameworkFiles.sessionOf(config.reportRoot(replay.id))
      found.foreach(sessions.put(replay.id, _))
      found
    }

  private def newId(): String = {
    val bytes = new Array[Byte](ReplayService.IdBytes)
    random.nextBytes(bytes)
    bytes.map(byte => f"$byte%02x").mkString
  }
}

object ReplayService {
  // An id is 12 hex digits. It is not a secret: it only has to be unique and safe in a URL and a folder name.
  private val IdBytes = 6
  private val IdPattern = "[0-9a-f]{12}".r
  private val ListLimit = 200
}

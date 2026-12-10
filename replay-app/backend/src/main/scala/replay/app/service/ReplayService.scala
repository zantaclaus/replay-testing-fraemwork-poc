package replay.app.service

import java.nio.file.Path
import java.security.SecureRandom
import java.time.Clock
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
import replay.app.run.HourProgress
import replay.app.run.ReportSummary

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

// Everything the page of one replay shows. `ahead` is set while the replay waits, `progress` while it runs,
// and `report` once it is done.
final case class ReplayStatus(
    replay: Replay,
    ahead: Option[Int],
    progress: Option[ReplayProgress],
    report: Option[ReportSummary]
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
        createdAt = clock.instant(),
        startedAt = None,
        finishedAt = None,
        totals = None
      )
      repository.insert(replay)
      enqueue(replay.id)
      replay
    }

  def list(): Vector[Replay] = repository.newest(ReplayService.ListLimit)

  def status(id: String): Either[ServiceFailure, ReplayStatus] =
    find(id).map { replay =>
      ReplayStatus(
        replay = replay,
        ahead = Some(replay).filter(_.state == ReplayState.Queued).map(repository.ahead),
        progress = Some(replay).filter(_.state.running).map(progress),
        report = Some(replay).filter(_.state == ReplayState.Done).flatMap(done =>
          frameworkFiles.report(config.reportRoot(done.id))
        )
      )
    }

  // The full report: the page that the framework wrote for this replay.
  def reportPage(id: String): Either[ServiceFailure, Path] =
    find(id).flatMap { replay =>
      frameworkFiles.reportPage(config.reportRoot(replay.id))
        .toRight(NotFound(s"The replay $id has no report yet."))
    }

  private def find(id: String): Either[ServiceFailure, Replay] =
    Some(id).filter(ReplayService.IdPattern.matches(_)).flatMap(repository.find)
      .toRight(NotFound(s"There is no replay '$id'."))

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

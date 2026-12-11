package replay.app.run

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.util.concurrent.atomic.AtomicBoolean
import org.slf4j.LoggerFactory
import replay.app.config.AppConfig
import replay.app.db.ReplayRepository
import replay.app.image.HandlerLister
import replay.app.image.ImageCatalog
import replay.app.image.ImageFiles
import replay.app.model.Replay
import replay.app.model.ReplayState
import replay.app.model.VerdictCounts
import scala.jdk.CollectionConverters._
import scala.util.Try

// Runs one replay from start to end: pull the hours that are missing, replay every hour, read the result.
// Both steps are commands of the framework, each in a JVM of its own, on the jars of the picked image.
final class ReplayRunner(
    config: AppConfig,
    repository: ReplayRepository,
    imageCatalog: ImageCatalog,
    childJvm: ChildJvm,
    frameworkFiles: FrameworkFiles,
    clock: Clock
) {

  import ReplayRunner._

  private val log = LoggerFactory.getLogger(getClass)

  private val stopping = new AtomicBoolean(false)

  // When the App stops. The replay that runs now is then cut off, and its outcome is not a result of the replay:
  // its state stays as it is, and the next start of the App gives it the failure of a stopped App.
  def stop(): Unit = stopping.set(true)

  // Never throws: the queue must go on with the next replay, whatever happened to this one.
  def run(id: String): Unit =
    Try {
      repository.find(id).filter(_.state == ReplayState.Queued && !stopping.get).foreach { replay =>
        log.info(s"replay $id starts: ${replay.handler} of ${replay.image.reference}, ${replay.window.hourCount} hours")
        val outcome =
          Try(steps(replay)).toEither.left.map(error => s"The App could not run this replay: $error").flatten
        outcome match {
          case _ if stopping.get =>
            log.info(s"replay $id was cut off because the App stops")
          case Right(totals) =>
            repository.markDone(id = id, totals = totals, at = clock.instant())
            log.info(s"replay $id is done: ${totals.runs} runs")
          case Left(failure) =>
            repository.markFailed(id = id, failure = failure, at = clock.instant())
            log.warn(s"replay $id failed: $failure")
        }
      }
    }.failed.foreach(error => log.error(s"replay $id could not be saved", error))

  private def steps(replay: Replay): Either[String, VerdictCounts] =
    for {
      files <- imageCatalog.files(replay.image)
      // Counted before the pull, so that the pages can tell the missing hours from the ones that were there.
      present = frameworkFiles.pulledRuns(handler = replay.handler, hourKeys = replay.window.hourKeys).size
      _ = repository.markPulling(id = replay.id, at = clock.instant(), hoursPresent = present)
      _ <- step(replay = replay, files = files, mainClass = PullMain, name = PullStep)
      _ = repository.markReplaying(replay.id)
      _ <- step(replay = replay, files = files, mainClass = ReplayMain, name = ReplayStep)
      report <- frameworkFiles.report(config.reportRoot(replay.id)).left.map {
        case ReportProblem.Missing => "The replay ended, but it wrote no report."
        case ReportProblem.Unreadable(why) => s"The replay ended, but the App cannot read its report. The report $why."
      }
    } yield report.totals

  private def step(replay: Replay, files: ImageFiles, mainClass: String, name: String): Either[String, Unit] = {
    val directory = config.replayDirectory(replay.id)
    val stepLog = directory.resolve(s"$name.log")
    val command = ChildCommand(
      mainClass = mainClass,
      classpath = HandlerLister.runtimeJars(config.runtimeLib) ++ files.jars,
      arguments = arguments(replay = replay, files = files),
      workDirectory = directory,
      heapMb = config.heapMb
    )
    childJvm.run(command = command, log = stepLog).flatMap {
      case 0 => Right(())
      case code => Left(failure(name = name, exitCode = code, stepLog = stepLog))
    }
  }

  // The settings of the App first, then what this replay asks for. Each becomes one --name=value.
  private def arguments(replay: Replay, files: ImageFiles): Vector[String] =
    (config.replayOptions ++ Map(
      "agent" -> replay.handler,
      "from" -> replay.window.fromKey,
      "to" -> replay.window.toKey,
      "dataRoot" -> config.dataRoot.toString,
      "reportRoot" -> config.reportRoot(replay.id).toString
    ) ++ files.sourceRoot.map(root => "sourceRoots" -> root.toString)).toVector.sorted.map { case (option, value) =>
      s"--$option=$value"
    }

  // The exit code of the framework says what kind of problem stopped it. For the kinds that the framework words
  // itself from counts, hour keys and folders, its last error line is shown. For the rest, the log has the details.
  private def failure(name: String, exitCode: Int, stepLog: Path): String = {
    val said = Some(exitCode).filter(ShownExitCodes.contains).flatMap(_ => lastError(stepLog))
    said match {
      case Some(line) => s"The $name step stopped: $line"
      case None => s"The $name step ended with exit code $exitCode. The log on the server has the details: $stepLog"
    }
  }

  private def lastError(stepLog: Path): Option[String] =
    Try(Files.readAllLines(stepLog, StandardCharsets.UTF_8).asScala.toVector).toOption
      .flatMap(_.collect { case ErrorLine(message) => message }.lastOption)
}

object ReplayRunner {
  val PullStep = "pull"
  val ReplayStep = "replay"

  // Commands of the framework. Sync fills the local store and replays nothing. Replay then finds every hour local.
  private val PullMain = "replay.cli.ReplaySyncMain"
  private val ReplayMain = "replay.cli.ReplayMain"

  // Setup (10), pre-check (11) and reading or writing (12): see replay.model.ExitCode in the framework.
  private val ShownExitCodes = Set(10, 11, 12)

  // An error line of the framework: the time, the level, the kind of error, then the message.
  private val ErrorLine = """\d\d:\d\d:\d\d SEVERE\s+[A-Z]+: (.*)""".r
}

package replay.app.run

import io.circe.Decoder
import io.circe.generic.semiauto.deriveDecoder
import io.circe.parser.decode
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import replay.app.model.VerdictCounts
import scala.jdk.CollectionConverters._
import scala.util.Try
import scala.util.Using

// One hour of a replay, as the framework's files tell it.
final case class HourProgress(
    hour: String,
    ended: Boolean,
    runsReplayed: Long,
    counts: VerdictCounts
)

// How one hour came into the store: its runs, and how long its pull took and when it ended, where the store says so.
final case class PulledHour(
    runs: Long,
    syncMs: Option[Long],
    createdAt: Option[Instant]
)

// Why the App has no report to show.
sealed abstract class ReportProblem

object ReportProblem {
  // The framework wrote no report under the folder.
  case object Missing extends ReportProblem
  // There is a report, and the App cannot read it. `why` ends the sentence "The report ...".
  final case class Unreadable(why: String) extends ReportProblem
}

// What the App reads of the files that the framework writes under its data root and its report folder.
// Under the data root it reads counts, hour keys and fixed words only, never a recorded run. Of a report it reads
// what the framework wrote for a reader: see FrameworkReport.
// The layout is the one of docs/2-architecture.md, section 2.5:
//
//     <dataRoot>/store/<task handler>/<yyyyMMdd>/<HH>/manifest.json       an hour that is pulled
//     <dataRoot>/sessions/<session>/session.json                          what a session was asked to do
//     <dataRoot>/sessions/<session>/units/<hour>/unit.json                an hour that is replayed
//     <dataRoot>/sessions/<session>/units/<hour>/replay-progress.json     an hour that is being replayed
//     <reportRoot>/<session>/report.json and report.html                  the report
final class FrameworkFiles(dataRoot: Path) {

  import FrameworkFiles._

  // Every one of these hours that is in the store already.
  def pulled(handler: String, hourKeys: Vector[String]): Map[String, PulledHour] =
    hourKeys.flatMap { key =>
      val (day, hour) = key.splitAt(DayLength)
      val manifest = dataRoot.resolve("store").resolve(handler).resolve(day).resolve(hour).resolve("manifest.json")
      read[Manifest](manifest).map { pack =>
        key -> PulledHour(
          runs = pack.runs,
          syncMs = pack.syncMs,
          createdAt = pack.createdAt.flatMap(text => Try(Instant.parse(text)).toOption)
        )
      }
    }.toMap

  // The runs of every one of these hours that is in the store already.
  def pulledRuns(handler: String, hourKeys: Vector[String]): Map[String, Long] =
    pulled(handler = handler, hourKeys = hourKeys).map { case (key, hour) => key -> hour.runs }

  // The session of the framework that writes its report under this folder. The newest sessions are tried first.
  def sessionOf(reportRoot: Path): Option[String] = {
    val sessions = dataRoot.resolve("sessions")
    val names =
      if (Files.isDirectory(sessions))
        Using.resource(Files.list(sessions))(_.iterator().asScala.map(_.getFileName.toString).toVector)
      else Vector.empty
    // The name of a session starts with its date. The folders of a pull alone start with a word.
    names.filter(_.headOption.exists(_.isDigit)).sorted.reverse.find { name =>
      read[Session](sessions.resolve(name).resolve("session.json"))
        .exists(_.options.get("reportRoot").contains(reportRoot.toString))
    }
  }

  // Where every hour of a session stands.
  def hours(session: String, hourKeys: Vector[String]): Vector[HourProgress] =
    hourKeys.map { key =>
      val unit = dataRoot.resolve("sessions").resolve(session).resolve("units").resolve(key)
      read[UnitSummary](unit.resolve("unit.json")) match {
        // A summary is there once the hour ended: replayed, or failed as a whole.
        case Some(summary) =>
          HourProgress(
            hour = key,
            ended = true,
            runsReplayed = summary.runs,
            counts = VerdictCounts.of(runs = summary.runs, verdicts = summary.verdicts)
          )
        case None =>
          HourProgress(
            hour = key,
            ended = false,
            runsReplayed = read[UnitProgress](unit.resolve("replay-progress.json")).fold(0L)(_.runsDone),
            counts = VerdictCounts.empty
          )
      }
    }

  // Whether a session started to replay one of these hours. A worker writes its progress file from its first
  // moment, and an hour that ended has its summary. Before the first worker, the session has neither.
  def replayStarted(session: String, hourKeys: Vector[String]): Boolean =
    hourKeys.exists { key =>
      val unit = dataRoot.resolve("sessions").resolve(session).resolve("units").resolve(key)
      Files.isRegularFile(unit.resolve("unit.json")) || Files.isRegularFile(unit.resolve("replay-progress.json"))
    }

  // The report of a replay. A replay that the framework ended well always has one.
  def report(reportRoot: Path): Either[ReportProblem, FrameworkReport] =
    reportFolder(reportRoot).toRight[ReportProblem](ReportProblem.Missing).flatMap { folder =>
      Try(Files.readString(folder.resolve("report.json"), StandardCharsets.UTF_8)).toEither.left
        .map(_ => "cannot be opened")
        .flatMap(FrameworkReport.parse)
        .left
        .map(ReportProblem.Unreadable(_))
    }

  // The page that the framework wrote. It needs no network and shows values of allowed fields only.
  def reportPage(reportRoot: Path): Option[Path] =
    reportFolder(reportRoot).map(_.resolve("report.html")).filter(Files.isRegularFile(_))

  // A replay has a report folder of its own, and the framework writes one folder for its session into it.
  private def reportFolder(reportRoot: Path): Option[Path] =
    if (Files.isDirectory(reportRoot))
      Using.resource(Files.list(reportRoot))(_.iterator().asScala.toVector)
        .filter(folder => Files.isRegularFile(folder.resolve("report.json")))
        .sortBy(_.getFileName.toString)
        .lastOption
    else None

  // No file, half a file and a file of another shape all mean "nothing to tell yet".
  private def read[A: Decoder](file: Path): Option[A] =
    Try(Files.readString(file, StandardCharsets.UTF_8)).toOption.flatMap(text => decode[A](text).toOption)
}

object FrameworkFiles {
  private val DayLength = 8

  // Only the fields that the App uses. The framework writes more.
  private final case class Manifest(runs: Long, syncMs: Option[Long], createdAt: Option[String])
  private final case class Session(options: Map[String, String])
  private final case class UnitSummary(runs: Long, verdicts: Map[String, Long])
  private final case class UnitProgress(runsDone: Long)

  private implicit val manifestDecoder: Decoder[Manifest] = deriveDecoder
  private implicit val sessionDecoder: Decoder[Session] = deriveDecoder
  private implicit val unitSummaryDecoder: Decoder[UnitSummary] = deriveDecoder
  private implicit val unitProgressDecoder: Decoder[UnitProgress] = deriveDecoder
}

package replay.cli

import cats.data.EitherT
import com.google.inject.Inject
import io.circe.jawn.decode
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import replay.config.ReplayOptions
import replay.logging.Logging
import replay.model.HourId
import replay.model.ReplayError
import replay.model.RunResult
import replay.precheck.Prechecks
import replay.replayer.HourReplay
import replay.session.SessionStore
import replay.store.DataLayout
import replay.store.PackReader
import replay.sync.HourSync
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.io.Source
import scala.util.Using

// R9: reproduces a few runs by id, in this JVM, so a debugger can be attached (./gradlew replayRun --debug-jvm).
// The runs come from the local store. Only when the hour is not there are they fetched by id.
class ReplayRunCommand @Inject() (
    replayOptions: ReplayOptions,
    dataLayout: DataLayout,
    prechecks: Prechecks,
    packReader: PackReader,
    hourSync: HourSync,
    hourReplay: HourReplay,
    sessionStore: SessionStore
)(implicit executionContext: ExecutionContext)
    extends Command
    with Logging {

  override def run(): EitherT[Future, ReplayError, Unit] = {
    val session = s"${SessionStore.AdhocPrefix}${sessionStore.newId()}"
    for {
      _ <- EitherT.fromEither[Future](prechecks.environment())
      hour <- EitherT.fromEither[Future](replayOptions.require("hour").flatMap(key =>
        HourId.parse(key).left.map(ReplayError.Setup(_))
      ))
      runIds <-
        EitherT.fromEither[Future](
          replayOptions.require("runIds").map(_.split(",").toVector.map(_.trim).filter(_.nonEmpty))
        )
      pack <- localPack(hour = hour, session = session, runIds = runIds)
      output = dataLayout.unitDirectory(session = session, hour = hour)
      summary <- EitherT.fromEither[Future](hourReplay.run(
        hour = hour,
        pack = pack,
        output = output,
        wanted = Some(runIds.toSet)
      ))
      results <- EitherT.fromEither[Future](readResults(output.resolve(DataLayout.ResultsFile)))
    } yield {
      results.foreach(print)
      val missing = runIds.filterNot(results.map(_.runId).toSet)
      if (missing.nonEmpty) log.warn(s"not found in hour ${hour.key}: ${missing.mkString(", ")}")
      log.info(s"replayed ${summary.runs} of ${runIds.size} runs · details in $output")
    }
  }

  private def localPack(hour: HourId, session: String, runIds: Vector[String]): EitherT[Future, ReplayError, Path] = {
    val stored = dataLayout.packDirectory(hour)
    if (packReader.exists(stored)) EitherT.rightT[Future, ReplayError](stored)
    else {
      val adhoc = dataLayout.adhocPackDirectory(session = session, hour = hour)
      log.info(s"hour ${hour.key} is not in the local store, fetching ${runIds.size} runs by id")
      hourSync.someRuns(hour = hour, session = session, target = adhoc, runIds = runIds).map(_ => adhoc)
    }
  }

  private def readResults(file: Path): Either[ReplayError, Vector[RunResult]] =
    Using(Source.fromInputStream(new GZIPInputStream(Files.newInputStream(file)), "UTF-8")) { source =>
      source.getLines().flatMap(line => decode[RunResult](line).toOption).toVector
    }.toEither.left.map(error => ReplayError.Io(s"cannot read $file: $error"))

  private def print(result: RunResult): Unit = {
    val reason = if (result.reason.detail.isEmpty) "" else s" · ${result.reason.kind.name}: ${result.reason.detail}"
    log.info(f"${result.runId} · ${result.verdict.title}$reason · ${result.micros / 1000.0}%.1f ms")
    result.differences.foreach { difference =>
      val values = Seq(
        difference.recorded.map(value => s"recorded $value"),
        difference.replayed.map(value => s"replayed $value")
      ).flatten
      val rule = difference.ruleId.fold("")(id => s" · covered by rule $id")
      log.info(
        s"    ${difference.scope.name} ${difference.path} · ${difference.kind.name}${values.mkString(" · ", " · ", "")}$rule"
      )
    }
  }
}

package replay.cli

import cats.data.EitherT
import com.google.inject.Inject
import io.circe.syntax.EncoderOps
import java.nio.file.Files
import replay.config.ReplayOptions
import replay.logging.Logging
import replay.model.ReplayError
import replay.precheck.Prechecks
import replay.session.SessionComparer
import replay.session.SessionComparison
import replay.session.SessionStore
import replay.store.DataLayout
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.util.Try

// R9: what changed between two sessions. It answers "did my fix work, and did it break anything else?".
class ReplayCompareCommand @Inject() (
    replayOptions: ReplayOptions,
    dataLayout: DataLayout,
    prechecks: Prechecks,
    sessionStore: SessionStore,
    sessionComparer: SessionComparer
)(implicit executionContext: ExecutionContext)
    extends Command
    with Logging {

  private val MaxPrinted = 10

  override def run(): EitherT[Future, ReplayError, Unit] =
    EitherT.fromEither[Future] {
      for {
        // S1: the comparison names recorded runs, and it is written into the report folder.
        _ <- prechecks.storeEnvironment()
        base <- replayOptions.require("base").flatMap(sessionStore.load)
        head <- replayOptions.require("head").flatMap(sessionStore.load)
        comparison <- sessionComparer.compare(base = base, head = head)
        file <- write(comparison)
      } yield print(comparison = comparison, file = file)
    }

  private def write(comparison: SessionComparison): Either[ReplayError, String] =
    Try {
      val directory = dataLayout.reportDirectory(comparison.head)
      Files.createDirectories(directory)
      Files.writeString(directory.resolve(s"compare-with-${comparison.base}.json"), comparison.asJson.spaces2).toString
    }.toEither.left.map(error => ReplayError.Io(s"cannot write the comparison: $error"))

  private def print(comparison: SessionComparison, file: String): Unit = {
    log.info(f"compare     base ${comparison.base} · head ${comparison.head} · ${comparison.inBoth}%,d runs in both")
    log.info(f"fixed       ${comparison.fixed}%,d runs (not a Match before, a Match now)")
    log.info(f"broken      ${comparison.broken}%,d runs (a Match before, not a Match now)")
    log.info(f"moved       ${comparison.moved}%,d runs (another verdict or reason)")
    log.info(f"same        ${comparison.same}%,d runs")
    log.info(f"not in both ${comparison.onlyInBase}%,d only in base · ${comparison.onlyInHead}%,d only in head")
    comparison.examples.filterNot(_.kind == SessionComparison.Fixed).take(MaxPrinted).foreach { change =>
      log.info(s"    ${change.kind} ${change.runId} (hour ${change.hour}): ${change.before} -> ${change.after}")
    }
    log.info(s"details     $file")
  }
}

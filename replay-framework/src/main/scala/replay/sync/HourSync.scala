package replay.sync

import cats.data.EitherT
import com.google.inject.Inject
import com.google.inject.Singleton
import java.nio.file.Path
import replay.config.ReplaySettings
import replay.logging.Logging
import replay.model.HourId
import replay.model.ReplayError
import replay.model.UnitProgress
import replay.progress.WorkerProgress
import replay.source.FetchSummary
import replay.source.RunSource
import replay.store.PackManifest
import replay.store.PackWriter
import replay.store.SyncStats
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.util.control.NonFatal

// The sync step of one hour: warehouse -> pack. It knows nothing about the code under test.
@Singleton
class HourSync @Inject() (
    replaySettings: ReplaySettings,
    runSource: RunSource,
    packAssembler: PackAssembler,
    packWriter: PackWriter,
    workerProgress: WorkerProgress
)(implicit executionContext: ExecutionContext)
    extends Logging {

  def wholeHour(hour: HourId, session: String, target: Path): EitherT[Future, ReplayError, PackManifest] =
    run(hour = hour, session = session, target = target) {
      runSource.fetchRuns(hour = hour, batchSize = replaySettings.batchSize, sink = packAssembler)
    }

  // R9: a few runs by id, for replayRun when the hour is not in the store.
  def someRuns(
      hour: HourId,
      session: String,
      target: Path,
      runIds: Vector[String]
  ): EitherT[Future, ReplayError, PackManifest] =
    run(hour = hour, session = session, target = target) {
      runSource.fetchRunsById(hour = hour, runIds = runIds, sink = packAssembler)
    }

  private def run(hour: HourId, session: String, target: Path)(
      fetch: => EitherT[Future, ReplayError, FetchSummary]
  ): EitherT[Future, ReplayError, PackManifest] = {
    val started = System.currentTimeMillis()
    packAssembler.start(hour)
    val synced = for {
      _ <- EitherT.fromEither[Future](packWriter.start(hour = hour, session = session, target = target))
      _ = workerProgress.enter(UnitProgress.Pulling)
      fetched <- fetch
      _ = workerProgress.enter(UnitProgress.Finishing)
      manifest <- EitherT.fromEither[Future](
        packWriter.finish(
          SyncStats(
            rawBytes = packAssembler.rawBytes,
            queries = fetched.queries,
            syncMs = System.currentTimeMillis() - started
          )
        )
      )
    } yield manifest

    // R15: whatever went wrong, the half-built pack is removed.
    EitherT(
      synced.value
        .recover { case NonFatal(error) => Left(ReplayError.Fatal(s"sync of hour ${hour.key} failed: $error")) }
        .map { result =>
          if (result.isLeft) packWriter.abort()
          result
        }
    )
  }
}

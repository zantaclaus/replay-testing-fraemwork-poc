package replay.cli

import cats.data.EitherT
import com.google.inject.Inject
import java.nio.file.Files
import replay.config.ReplayOptions
import replay.model.HourId
import replay.model.ReplayError
import replay.precheck.Prechecks
import replay.progress.WorkerProgress
import replay.replayer.HourReplay
import replay.session.Scheduler
import replay.session.WorkerHeapSampler
import replay.store.DataLayout
import replay.store.PackWriter
import replay.sync.HourSync
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.jdk.CollectionConverters._

// One step of one hour, in a child JVM started by the scheduler.
class UnitWorkerCommand @Inject() (
    replayOptions: ReplayOptions,
    dataLayout: DataLayout,
    prechecks: Prechecks,
    hourSync: HourSync,
    hourReplay: HourReplay,
    packWriter: PackWriter,
    workerHeapSampler: WorkerHeapSampler,
    workerProgress: WorkerProgress
)(implicit executionContext: ExecutionContext)
    extends Command {

  override def run(): EitherT[Future, ReplayError, Unit] = {
    // R15: an interrupted sync leaves nothing behind.
    Runtime.getRuntime.addShutdownHook(new Thread(() => packWriter.abort()))
    val arguments = for {
      _ <- prechecks.timeZone()
      step <- replayOptions.require("step")
      session <- replayOptions.require("session")
      hour <- replayOptions.require("hour").flatMap(key => HourId.parse(key).left.map(ReplayError.Setup(_)))
    } yield (step, session, hour)

    arguments.foreach { case (step, session, hour) =>
      workerHeapSampler.start(
        dataLayout.unitDirectory(session = session, hour = hour).resolve(WorkerHeapSampler.fileName(step))
      )
      workerProgress.start(
        file = dataLayout.progressFile(session = session, hour = hour, step = step),
        step = step,
        hour = hour
      )
    }
    EitherT.fromEither[Future](arguments).flatMap {
      case (Scheduler.SyncStep, session, hour) =>
        hourSync.wholeHour(hour = hour, session = session, target = dataLayout.packDirectory(hour)).map(_ => ())
      case (Scheduler.ReplayStep, session, hour) =>
        EitherT.fromEither[Future](
          hourReplay
            .run(
              hour = hour,
              pack = dataLayout.packDirectory(hour),
              output = dataLayout.unitDirectory(session = session, hour = hour),
              wanted = wantedRuns(session = session, hour = hour)
            )
            .map(_ => ())
        )
      case (other, _, _) => EitherT.leftT[Future, Unit](ReplayError.Setup(s"unknown step '$other'"))
    }
  }

  // The middle loop leaves a list of run ids for the hour. Without a list, every run of the hour is replayed.
  private def wantedRuns(session: String, hour: HourId): Option[Set[String]] = {
    val file = dataLayout.unitDirectory(session = session, hour = hour).resolve(DataLayout.WantedFile)
    if (Files.isRegularFile(file)) Some(Files.readAllLines(file).asScala.toSet) else None
  }
}

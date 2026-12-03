package replay.session

import com.google.inject.Inject
import com.google.inject.Singleton
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import replay.config.ReplayOptions
import replay.config.ReplaySettings
import replay.coverage.CoverageAgent
import replay.model.HourId
import replay.store.DataLayout
import scala.jdk.CollectionConverters._
import scala.util.Try

// One worker JVM that runs right now.
final case class RunningWorker(
    step: String,
    hour: HourId,
    session: String,
    pid: Long,
    startedAtMs: Long
)

// Runs one step of one hour in its own JVM, so a broken hour fails alone (R12).
@Singleton
class WorkerLauncher @Inject() (
    replaySettings: ReplaySettings,
    dataLayout: DataLayout,
    coverageAgent: CoverageAgent
) {

  private val WorkerMain = "replay.cli.UnitWorkerMain"
  private val OutOfMemoryExit = 3

  // A stopped worker gets this long to end, so that what it left behind can be removed after it.
  private val StopWaitSeconds = 5L

  private val running = new ConcurrentHashMap[Process, RunningWorker]()
  // R15, N2: an interrupt stops the session, and from then on no worker may start. The queues of the scheduler still
  // hand over the next hours while the JVM ends. A worker that starts then would run to its end with nothing to stop
  // it, and it would count against the cap of the warehouse.
  private var stopped = false

  def run(step: String, hour: HourId, session: String, replayOptions: ReplayOptions): Either[String, Unit] =
    Try {
      val directory = dataLayout.unitDirectory(session = session, hour = hour)
      Files.createDirectories(directory)
      val log = dataLayout.stepLog(session = session, hour = hour, step = step)
      val arguments = replayOptions.updated(name = "step", value = step).updated(name = "hour", value = hour.key)
        .updated(name = "session", value = session).asArguments
      // R6: only the replay step runs code under test, so only it is measured.
      val coverage =
        if (step == Scheduler.ReplayStep) coverageAgent.jvmArguments(directory.resolve(DataLayout.CoverageFile))
        else Vector.empty
      val builder = new ProcessBuilder((jvm ++ coverage ++ Vector(WorkerMain) ++ arguments).asJava)
      builder.redirectErrorStream(true).redirectOutput(log.toFile)
      // The classpath goes through the environment: it is too long for some command lines.
      builder.environment().put("CLASSPATH", System.getProperty("java.class.path"))
      start(builder = builder, step = step, hour = hour, session = session).map { process =>
        val exit = process.waitFor()
        running.remove(process)
        exit -> log
      }
    }.toEither.left.map(error => s"the $step worker could not start: $error").flatMap {
      case None => Left(s"the $step worker was not started: the session is stopped")
      case Some((0, _)) => Right(())
      case Some((OutOfMemoryExit, _)) =>
        Left(s"the $step worker ran out of memory (heap ${replaySettings.heapMb} MB)")
      case Some((exit, log)) => Left(s"the $step worker exited with code $exit, see $log")
    }

  // Stops every worker that runs, and lets no worker start afterwards. It returns when the workers have ended.
  def stopAll(): Unit = {
    val stopping = synchronized {
      stopped = true
      running.keySet.asScala.toVector
    }
    stopping.foreach(_.destroyForcibly())
    stopping.foreach(process => Try(process.waitFor(StopWaitSeconds, TimeUnit.SECONDS)))
  }

  // A start and a stop never overlap, so no worker can start behind a stop.
  private def start(builder: ProcessBuilder, step: String, hour: HourId, session: String): Option[Process] =
    synchronized {
      if (stopped) None
      else {
        val process = builder.start()
        running.put(
          process,
          RunningWorker(
            step = step,
            hour = hour,
            session = session,
            pid = process.pid(),
            startedAtMs = System.currentTimeMillis()
          )
        )
        Some(process)
      }
    }

  // R16: which process runs which step of which hour, for the progress on the console.
  def runningWorkers: Vector[RunningWorker] =
    running.asScala.toVector.collect { case (process, worker) if process.isAlive => worker }

  def runningPids: Vector[Long] = runningWorkers.map(_.pid)

  // N3: a fixed heap. S4: never a heap dump. N5: always the production time zone.
  private def jvm: Vector[String] = Vector(
    Paths.get(System.getProperty("java.home"), "bin", "java").toString,
    s"-Xmx${replaySettings.heapMb}m",
    "-XX:+ExitOnOutOfMemoryError",
    "-XX:-HeapDumpOnOutOfMemoryError",
    s"-Duser.timezone=${replaySettings.productionZone.getId}"
  )
}

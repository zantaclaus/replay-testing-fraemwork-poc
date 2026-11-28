package replay.session

import com.google.inject.Inject
import com.google.inject.Singleton
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.ConcurrentHashMap
import replay.config.ReplayOptions
import replay.config.ReplaySettings
import replay.coverage.CoverageAgent
import replay.model.HourId
import replay.store.DataLayout
import scala.jdk.CollectionConverters._
import scala.util.Try

// Runs one step of one hour in its own JVM, so a broken hour fails alone (R12).
@Singleton
class WorkerLauncher @Inject() (
    replaySettings: ReplaySettings,
    dataLayout: DataLayout,
    coverageAgent: CoverageAgent
) {

  private val WorkerMain = "replay.cli.UnitWorkerMain"
  private val OutOfMemoryExit = 3

  private val running = ConcurrentHashMap.newKeySet[Process]()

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
      val process = builder.start()
      running.add(process)
      val exit = process.waitFor()
      running.remove(process)
      exit -> log
    }.toEither.left.map(error => s"the $step worker could not start: $error").flatMap {
      case (0, _) => Right(())
      case (OutOfMemoryExit, _) => Left(s"the $step worker ran out of memory (heap ${replaySettings.heapMb} MB)")
      case (exit, log) => Left(s"the $step worker exited with code $exit, see $log")
    }

  def stopAll(): Unit = running.asScala.foreach(_.destroyForcibly())

  def runningPids: Vector[Long] = running.asScala.toVector.filter(_.isAlive).map(_.pid())

  // N3: a fixed heap. S4: never a heap dump. N5: always the production time zone.
  private def jvm: Vector[String] = Vector(
    Paths.get(System.getProperty("java.home"), "bin", "java").toString,
    s"-Xmx${replaySettings.heapMb}m",
    "-XX:+ExitOnOutOfMemoryError",
    "-XX:-HeapDumpOnOutOfMemoryError",
    s"-Duser.timezone=${replaySettings.productionZone.getId}"
  )
}

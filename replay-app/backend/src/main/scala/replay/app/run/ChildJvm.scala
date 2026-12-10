package replay.app.run

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import replay.app.db.Database
import scala.concurrent.duration.FiniteDuration
import scala.jdk.CollectionConverters._
import scala.util.Try

// One Java program to start: its main class, what is on its classpath, and what it is told.
final case class ChildCommand(
    mainClass: String,
    classpath: Vector[Path],
    arguments: Vector[String],
    workDirectory: Path,
    heapMb: Int
)

// Code of an image never runs inside the App: it runs in a JVM of its own, and the App reads what that JVM leaves.
trait ChildJvm {

  // Runs the command and waits for its end. Everything it prints goes to `log`. Returns its exit code.
  def run(command: ChildCommand, log: Path): Either[String, Int]

  // Runs a short command and returns the lines it printed. A command that takes longer than `limit` is stopped.
  def capture(command: ChildCommand, limit: FiniteDuration): Either[String, Vector[String]]

  // Stops every child that still runs. The App calls it when it stops itself.
  def stopAll(): Unit
}

final class LocalChildJvm(productionZone: ZoneId) extends ChildJvm {

  private val running = ConcurrentHashMap.newKeySet[Process]()

  // Set when the App stops. From then on no child starts.
  private val stopped = new AtomicBoolean(false)

  override def run(command: ChildCommand, log: Path): Either[String, Int] =
    if (stopped.get) Left(notStarted(command))
    else
      Try {
        Files.createDirectories(log.getParent)
        val process = builder(command).redirectErrorStream(true).redirectOutput(log.toFile).start()
        track(process)
        try process.waitFor()
        finally {
          running.remove(process)
          ()
        }
      }.toEither.left.map(error => s"${command.mainClass} could not start: $error")

  override def capture(command: ChildCommand, limit: FiniteDuration): Either[String, Vector[String]] =
    if (stopped.get) Left(notStarted(command))
    else captured(command = command, limit = limit)

  // A child gets the normal stop signal first: the framework then stops its own workers and cleans up.
  override def stopAll(): Unit = {
    stopped.set(true)
    running.asScala.foreach(_.destroy())
  }

  private def captured(command: ChildCommand, limit: FiniteDuration): Either[String, Vector[String]] =
    Try {
      val output = Files.createTempFile("replay-app-child", ".out")
      try {
        // What the JVM itself says goes to the error stream, so only the lines of the command are captured.
        val process = builder(command)
          .redirectError(ProcessBuilder.Redirect.DISCARD)
          .redirectOutput(output.toFile)
          .start()
        track(process)
        try
          if (process.waitFor(limit.toMillis, TimeUnit.MILLISECONDS))
            if (process.exitValue() == 0) Right(Files.readAllLines(output, StandardCharsets.UTF_8).asScala.toVector)
            else Left(s"${command.mainClass} ended with exit code ${process.exitValue()}")
          else {
            process.destroyForcibly()
            Left(s"${command.mainClass} did not end within ${limit.toSeconds} seconds")
          }
        finally {
          running.remove(process)
          ()
        }
      } finally {
        Files.deleteIfExists(output)
        ()
      }
    }.toEither.left.map(error => s"${command.mainClass} could not start: $error").flatten

  // A child that started in the moment the App stops is not in the list that stopAll went through, so it is
  // stopped here: no child stays behind when the App is gone.
  private def track(process: Process): Unit = {
    running.add(process)
    if (stopped.get) process.destroy()
  }

  private def notStarted(command: ChildCommand): String =
    s"${command.mainClass} was not started, because the App stops"

  private def builder(command: ChildCommand): ProcessBuilder = {
    Files.createDirectories(command.workDirectory)
    val builder = new ProcessBuilder((jvm(command.heapMb) ++ Vector(command.mainClass) ++ command.arguments).asJava)
    builder.directory(command.workDirectory.toFile)
    // The classpath goes through the environment: it is too long for some command lines.
    builder.environment().put("CLASSPATH", command.classpath.map(_.toString).mkString(File.pathSeparator))
    // The login of the App's database is not for the code that is replayed.
    builder.environment().remove(Database.UserVariable)
    builder.environment().remove(Database.PasswordVariable)
    builder
  }

  // A fixed heap, never a heap dump, always the production time zone: what the framework asks of every replay JVM.
  private def jvm(heapMb: Int): Vector[String] = Vector(
    Paths.get(System.getProperty("java.home"), "bin", "java").toString,
    s"-Xmx${heapMb}m",
    "-XX:-HeapDumpOnOutOfMemoryError",
    s"-Duser.timezone=${productionZone.getId}",
    "-Dstdout.encoding=UTF-8",
    "-Dstderr.encoding=UTF-8"
  )
}

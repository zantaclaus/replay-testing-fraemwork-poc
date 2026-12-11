package replay.app.npm

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.TimeUnit
import scala.concurrent.duration.FiniteDuration
import scala.util.Try

// The programs of this computer. A trait, so that the specs need no Node.
trait Programs {

  // Runs a short program and returns what it printed. A program that takes longer than `limit` is stopped.
  // Left: it did not start, with what the system said.
  def printed(command: Vector[String], limit: FiniteDuration): Either[String, String]

  // Runs a program in a folder and waits for its end. What it prints goes where the output of this JVM goes.
  // Right: its exit code. Left: it did not start, with what the system said.
  def run(command: Vector[String], folder: Path): Either[String, Int]
}

object SystemPrograms extends Programs {

  val onWindows: Boolean = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows")

  override def printed(command: Vector[String], limit: FiniteDuration): Either[String, String] = {
    // What the program prints goes to a file. So a program that it leaves behind cannot keep this JVM waiting.
    val output = Files.createTempFile("npm-starter", ".out")
    try
      started(new ProcessBuilder(command: _*).redirectErrorStream(true).redirectOutput(output.toFile)).map { process =>
        // The program gets no input, so it cannot wait for any.
        process.getOutputStream.close()
        if (!process.waitFor(limit.toMillis, TimeUnit.MILLISECONDS)) stopWithChildren(process = process, atOnce = true)
        // Not every program prints UTF-8. Bytes that are no UTF-8 become a mark, they are no error.
        new String(Files.readAllBytes(output), StandardCharsets.UTF_8)
      }
    finally {
      // Windows does not delete a file that a program still holds open. The file then stays in the temp folder.
      Try(Files.deleteIfExists(output))
      ()
    }
  }

  override def run(command: Vector[String], folder: Path): Either[String, Int] =
    started(new ProcessBuilder(command: _*).directory(folder.toFile).inheritIO()).map { process =>
      // When the build is stopped, this JVM gets the stop signal. The program and what it started must not stay behind.
      val stop = new Thread(() => stopWithChildren(process = process, atOnce = false))
      Runtime.getRuntime.addShutdownHook(stop)
      val exitCode = process.waitFor()
      // Fails when this JVM stops already. Then the hook runs anyway.
      Try(Runtime.getRuntime.removeShutdownHook(stop))
      exitCode
    }

  private def started(builder: ProcessBuilder): Either[String, Process] =
    Try(builder.start()).toEither.left.map(error => Option(error.getMessage).getOrElse(error.toString).trim)

  // `atOnce` leaves a program no time to clean up: for a program that did not end when it should.
  private def stopWithChildren(process: Process, atOnce: Boolean): Unit = {
    process.descendants().forEach { child =>
      if (atOnce) child.destroyForcibly() else child.destroy()
      ()
    }
    if (atOnce) process.destroyForcibly() else process.destroy()
    ()
  }
}

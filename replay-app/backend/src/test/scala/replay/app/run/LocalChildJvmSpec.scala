package replay.app.run

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.ZoneId
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.Millis
import org.scalatest.time.Seconds
import org.scalatest.time.Span
import org.scalatest.wordspec.AnyWordSpec
import replay.app.TestData
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters._
import scala.util.Try

// Real child JVMs. Each one runs ChildProbeMain, on the classpath of this spec.
class LocalChildJvmSpec extends AnyWordSpec with Matchers with Eventually {

  implicit override val patienceConfig: PatienceConfig =
    PatienceConfig(timeout = Span(30, Seconds), interval = Span(100, Millis))

  private val Probe = "replay.app.run.ChildProbeMain"

  private val classpath: Vector[Path] =
    System.getProperty("java.class.path").split(File.pathSeparator).toVector.filter(_.nonEmpty).map(Paths.get(_))

  private def probe(home: Path, arguments: String*): ChildCommand =
    ChildCommand(
      mainClass = Probe,
      classpath = classpath,
      arguments = arguments.toVector,
      workDirectory = home.resolve("work"),
      heapMb = 64
    )

  // A log also holds what the JVM itself says, for example about options that it picked up from the environment.
  // Those lines differ from machine to machine, so only the lines of the probe are compared.
  private def probeLines(log: Path): Vector[String] =
    Try(Files.readAllLines(log, StandardCharsets.UTF_8).asScala.toVector)
      .getOrElse(Vector.empty)
      .filterNot(_.startsWith("Picked up "))

  "A local child JVM" should {
    "start a command in the production zone, and return the lines it prints" in TestData.withFolder { home =>
      val childJvm = new LocalChildJvm(ZoneId.of("Europe/Paris"))

      childJvm.capture(command = probe(home, "one", "two"), limit = 60.seconds) shouldBe
        Right(Vector("zone Europe/Paris", "arguments one two"))
    }

    "write what a command prints to its log, and return its exit code" in TestData.withFolder { home =>
      val childJvm = new LocalChildJvm(ZoneId.of("UTC"))
      val log = home.resolve("logs").resolve("probe.log")

      childJvm.run(command = probe(home, "fail"), log = log) shouldBe Right(ChildProbeMain.FailExit)
      probeLines(log) shouldBe Vector("zone UTC", "arguments fail")
    }

    "tell when a command that it captures ends with an error" in TestData.withFolder { home =>
      val childJvm = new LocalChildJvm(ZoneId.of("UTC"))

      childJvm.capture(command = probe(home, "fail"), limit = 60.seconds) shouldBe
        Left(s"$Probe ended with exit code ${ChildProbeMain.FailExit}")
    }

    "stop a command that takes longer than its limit" in TestData.withFolder { home =>
      val childJvm = new LocalChildJvm(ZoneId.of("UTC"))

      childJvm.capture(command = probe(home, "wait"), limit = 2.seconds) shouldBe
        Left(s"$Probe did not end within 2 seconds")
    }

    "stop the child that runs when the App stops, and start no child after that" in TestData.withFolder { home =>
      val childJvm = new LocalChildJvm(ZoneId.of("UTC"))
      val log = home.resolve("probe.log")
      val running = Future(childJvm.run(command = probe(home, "wait"), log = log))(ExecutionContext.global)
      // The child is stopped also when it never comes up, so that this spec leaves no JVM behind.
      try eventually(probeLines(log) shouldBe Vector("zone UTC", "arguments wait"))
      finally childJvm.stopAll()

      // The exit code of a JVM that was told to stop: 143 after the stop signal, 1 on a system without that signal.
      Await.result(running, 30.seconds) should (be(Right(143)) or be(Right(1)))
      childJvm.run(command = probe(home), log = home.resolve("late.log")) shouldBe
        Left(s"$Probe was not started, because the App stops")
      childJvm.capture(command = probe(home), limit = 60.seconds) shouldBe
        Left(s"$Probe was not started, because the App stops")
      Files.exists(home.resolve("late.log")) shouldBe false
    }
  }
}

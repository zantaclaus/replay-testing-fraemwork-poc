package replay.app.npm

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scala.concurrent.duration.DurationInt
import scala.concurrent.duration.DurationLong

// Real programs, but no Node: each one is the JVM of this spec with ProbeMain.
class SystemProgramsSpec extends AnyWordSpec with Matchers {

  private val NoSuchProgram = "no-such-program-of-the-npm-starter-spec"

  private val probe: Vector[String] = Vector(
    Paths.get(System.getProperty("java.home"), "bin", "java").toString,
    "-cp",
    System.getProperty("java.class.path"),
    "replay.app.npm.ProbeMain"
  )

  private def withFolder(test: Path => Any): Unit = {
    val folder = Files.createTempDirectory("system-programs-spec")
    try {
      test(folder)
      ()
    } finally {
      Files.deleteIfExists(folder.resolve("probe.txt"))
      Files.deleteIfExists(folder)
      ()
    }
  }

  "The programs of the computer" should {
    "return what a short program printed" in {
      // The JVM can print lines of its own first, so the line of the probe is looked for.
      val printed = SystemPrograms.printed(command = probe ++ Vector("0", "print", "this"), limit = 60.seconds)

      printed.map(_.linesIterator.toVector) match {
        case Right(lines) => lines should contain("probe 0 print this")
        case Left(reason) => fail(reason)
      }
    }

    "stop a short program that does not end in time, and go on" in {
      val start = System.nanoTime()

      SystemPrograms.printed(command = probe ++ Vector("0", "wait"), limit = 1.second).isRight shouldBe true

      // The probe would wait for two minutes.
      (System.nanoTime() - start).nanos should be < 60.seconds
    }

    "say why a short program did not start" in {
      SystemPrograms.printed(command = Vector(NoSuchProgram, "--version"), limit = 60.seconds) match {
        case Left(reason) => reason should include(NoSuchProgram)
        case Right(text) => fail(s"The program started and printed: $text")
      }
    }

    "run a program in the folder, and return its exit code" in withFolder { folder =>
      SystemPrograms.run(command = probe ++ Vector("0", "write"), folder = folder) shouldBe Right(0)

      Files.readString(folder.resolve("probe.txt")) shouldBe "written by the probe"
    }

    "return the exit code of a program that failed" in withFolder { folder =>
      SystemPrograms.run(command = probe ++ Vector("3"), folder = folder) shouldBe Right(3)
    }

    "say why a program did not start" in withFolder { folder =>
      SystemPrograms.run(command = Vector(NoSuchProgram, "ci"), folder = folder) match {
        case Left(reason) => reason should include(NoSuchProgram)
        case Right(exitCode) => fail(s"The program started and ended with exit code $exitCode")
      }
    }
  }
}

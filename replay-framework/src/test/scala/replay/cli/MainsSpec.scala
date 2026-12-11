package replay.cli

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scala.jdk.CollectionConverters._

// Every main ends its JVM. So each one runs in a JVM of its own, started the way the scheduler starts a worker,
// with options that make its command stop at once in a way no other command does.
class MainsSpec extends AnyWordSpec with Matchers {

  private val TimeLimitSeconds = 120L
  // "12:34:56 SEVERE  SETUP: unknown step 'paint'": the time, the level, then what the tool says.
  private val LogLine = """\S+\s+\S+\s+(.*)""".r
  // The same, and only for a line that starts with a time: a JVM may print lines of its own before the tool does.
  private val TimedLine = """\d\d:\d\d:\d\d \S+\s+(.*)""".r

  private val dataRoot = Files.createTempDirectory("replay-mains-spec")
  private val reportRoot = Files.createTempDirectory("replay-mains-spec-reports")
  // A store of its own for the one main that really pulls, so that the other mains find nothing.
  private val panelRoot = Files.createTempDirectory("replay-mains-spec-panel")
  // A second start of ReplaySyncMain: a real pull of one small hour, by a Gradle that is quiet and has the plain
  // console. So the live panel has the terminal.
  private val WithPanel = "ReplaySyncMain, with the live panel"

  private case class Ended(
      exitCode: Int,
      lastLine: String
  )

  private case class Started(
      process: Process,
      output: Path
  )

  private val options = Map(
    "ReplayMain" -> Seq("--resume=20200101-000000-0000"),
    "ReplayRunMain" -> Seq("--hour=2026112722"),
    "ReplayCompareMain" -> Seq.empty,
    "ReplaySyncMain" -> Seq(
      "--from=2026112722",
      "--to=2026112723",
      "--dryRun=true",
      "--mock.runsPerHour=60",
      "--mock.payloadKb=1"
    ),
    "ReplayReportMain" -> Seq.empty,
    "ReplayProbeMain" -> Seq("--hour=2026112722", "--batchSizes=none"),
    "ReplayCleanMain" -> Seq("--session=../outside"),
    "UnitWorkerMain" -> Seq("--step=paint", "--session=mains-spec", "--hour=2026112722"),
    WithPanel -> Seq(
      s"--dataRoot=$panelRoot",
      "--from=2026112722",
      "--to=2026112723",
      "--mock.runsPerHour=60",
      "--mock.payloadKb=1",
      "--gradleConsole=Plain",
      "--gradleLogLevel=QUIET"
    )
  )

  // All mains run side by side: the spec then takes as long as the slowest of them. The name of the main is the
  // first word of the name of its start.
  private lazy val started: Map[String, Started] = options.map { case (name, own) =>
    name -> start(main = name.takeWhile(_ != ','), own = own)
  }

  private def start(main: String, own: Seq[String]): Started = {
    val output = Files.createTempFile("replay-mains-spec", ".log")
    val command = Vector(
      Paths.get(System.getProperty("java.home"), "bin", "java").toString,
      "-Xmx256m",
      "-Duser.timezone=UTC",
      s"replay.cli.$main",
      "--agent=fixture",
      s"--dataRoot=$dataRoot",
      s"--reportRoot=$reportRoot"
    ) ++ own
    val builder = new ProcessBuilder(command.asJava)
    builder.redirectErrorStream(true).redirectOutput(output.toFile)
    // The classpath goes through the environment, as it does for a worker: it is too long for some command lines.
    builder.environment().put("CLASSPATH", System.getProperty("java.class.path"))
    Started(process = builder.start(), output = output)
  }

  private def ended(main: String): Ended = {
    val running = started(main)
    if (running.process.waitFor(TimeLimitSeconds, TimeUnit.SECONDS))
      Ended(
        exitCode = running.process.exitValue(),
        lastLine = Files.readAllLines(running.output).asScala.lastOption.collect { case LogLine(said) => said }
          .getOrElse("")
      )
    else {
      running.process.destroyForcibly()
      fail(s"$main did not end within $TimeLimitSeconds seconds")
    }
  }

  "Mains" should {
    "end ReplayMain with the code of a refused resume when the session to resume is not there" in {
      ended("ReplayMain") shouldBe Ended(
        exitCode = 13,
        lastLine = "RESUMEREFUSED: session '20200101-000000-0000' cannot be read: java.nio.file.NoSuchFileException: " +
          dataRoot.resolve("sessions").resolve("20200101-000000-0000").resolve("session.json")
      )
    }

    "end ReplayRunMain with the setup code when no run ids are given" in {
      ended("ReplayRunMain") shouldBe Ended(exitCode = 10, lastLine = "SETUP: missing option -Preplay.runIds=...")
    }

    "end ReplayCompareMain with the setup code when no base session is given" in {
      ended("ReplayCompareMain") shouldBe Ended(exitCode = 10, lastLine = "SETUP: missing option -Preplay.base=...")
    }

    "end ReplaySyncMain with code 0 after a dry run" in {
      ended("ReplaySyncMain") shouldBe Ended(exitCode = 0, lastLine = "dry run     nothing was pulled")
    }

    "end ReplayReportMain with the setup code when there is no session to report" in {
      ended("ReplayReportMain") shouldBe
        Ended(exitCode = 10, lastLine = "SETUP: there is no earlier session of agent 'fixture'")
    }

    "end ReplayProbeMain with the setup code when the batch sizes are not numbers" in {
      ended("ReplayProbeMain") shouldBe Ended(
        exitCode = 10,
        lastLine = "SETUP: batchSizes must be a list of positive numbers, for example 250,500,1000"
      )
    }

    "end ReplayCleanMain with the setup code when the session id is not a folder name" in {
      ended("ReplayCleanMain") shouldBe Ended(exitCode = 10, lastLine = "SETUP: '../outside' is not a session id")
    }

    "write the lines and the live panel of ReplaySyncMain to one stream, in the order in which they come: the " +
      "first line, the screens, and the last lines under the last screen" in {
        val exitCode = ended(WithPanel).exitCode
        val output = Files.readString(started(WithPanel).output)
        val emptied = output.indexOf("\u001b[2J")
        val belowLastScreen = "\u001b[J"
        val lastScreenEnds = output.lastIndexOf(belowLastScreen)
        def told(part: String): Vector[String] =
          part.linesIterator.collect { case TimedLine(said) => said.take(12) }.toVector

        exitCode shouldBe 0
        emptied should be >= 0
        Vector(
          told(output.take(emptied)),
          told(output.slice(emptied, lastScreenEnds)),
          told(output.drop(lastScreenEnds + belowLastScreen.length))
        ) shouldBe Vector(Vector("sync        "), Vector.empty, Vector("lines       ", "synced      "))
        // No screen ends a line, so nothing scrolls, and the screens say how the session began and ended.
        output.slice(emptied, lastScreenEnds) should not include "\n"
        output.slice(emptied, lastScreenEnds) should (include("\u001b[1;1Hsession sync-") and include("ended       "))
      }

    "end UnitWorkerMain with the setup code when the step is unknown" in {
      ended("UnitWorkerMain") shouldBe Ended(exitCode = 10, lastLine = "SETUP: unknown step 'paint'")
    }
  }
}

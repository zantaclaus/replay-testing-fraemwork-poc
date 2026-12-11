package replay.cli

import io.circe.jawn.decode
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Level
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.mock.SyntheticRunSource
import replay.model.HourId
import replay.model.ReplayError
import replay.store.PackManifest
import scala.jdk.CollectionConverters._
import scala.util.Using

// Fills the local store with made-up hours of the fixture agent, sync worker JVMs included.
class ReplaySyncCommandSpec extends AnyWordSpec with Matchers {

  private val dataRoot = Files.createTempDirectory("replay-sync-command-spec")
  private val reportRoot = Files.createTempDirectory("replay-sync-command-spec-reports")
  private val store = dataRoot.resolve("store").resolve("fixture")
  private val sessions = dataRoot.resolve("sessions")
  private val staging = dataRoot.resolve("staging")
  // The last hour of a day, so that the hour after it has a folder of its own in the store.
  private val hour = HourId.parse("2026112723").toOption.get
  private val pack = store.resolve("20261127").resolve("23")
  private val settings = TestSettings.load(Map("mock.runsPerHour" -> "60"))
  private val roots = Seq(
    "--agent=fixture",
    s"--dataRoot=$dataRoot",
    s"--reportRoot=$reportRoot",
    "--mock.runsPerHour=60",
    "--mock.payloadKb=1"
  )

  private def sync(from: HourId, to: HourId, more: Seq[String] = Seq.empty): Either[ReplayError, Unit] =
    Bootstrap.run(
      arguments = roots ++ Seq(s"--from=${from.key}", s"--to=${to.key}") ++ more,
      command = classOf[ReplaySyncCommand]
    )

  private val SessionLine = """\d\d:\d\d:\d\d (INFO|WARNING) +(.*)""".r
  // What the live panel writes to a terminal: empty it, go to the first line, go to another line, clear the rest
  // of a line, and clear all that is below.
  private val Clear = "\u001b[2J"
  private val Top = "\u001b\\[1;1H"
  private val NextLine = "\u001b\\[\\d+;1H"
  private val ClearLine = "\u001b[K"
  private val ClearBelow = "\u001b[J"

  private def children(folder: Path): Vector[Path] =
    if (Files.isDirectory(folder)) Using.resource(Files.list(folder))(_.iterator().asScala.toVector.sorted)
    else Vector.empty

  private def fileNames(folder: Path): Set[String] =
    if (Files.isDirectory(folder))
      Using.resource(Files.walk(folder)) {
        _.iterator().asScala.filter(Files.isRegularFile(_)).map(_.getFileName.toString).toSet
      }
    else Set.empty

  private def manifest: PackManifest =
    decode[PackManifest](Files.readString(pack.resolve("manifest.json"))).toOption.get

  "ReplaySyncCommand" should {
    "say what a dry run would pull, and pull nothing" in {
      sync(from = hour, to = hour.next, more = Seq("--dryRun=true")) shouldBe Right(())

      Seq(store, sessions, staging).map(Files.exists(_)) shouldBe Seq(false, false, false)
    }

    "fill the local store with every recorded run of the window" in {
      val runs = SyntheticRunSource.runsIn(hour = hour, replaySettings = settings)

      sync(from = hour, to = hour.next) shouldBe Right(())

      (manifest.agent, manifest.hour, manifest.runs, manifest.queries) shouldBe (("fixture", hour.key, runs.toLong, 1L))
      Files.readAllLines(pack.resolve("runs.idx")).asScala.toVector.map(_.takeWhile(_ != '\t')) shouldBe
        (0 until runs).toVector.map(index => SyntheticRunSource.runId(hour = hour, index = index))
    }

    "replay nothing, write no report, and leave nothing half built" in {
      // The worker's log is in a folder of the sync itself, which is not a session that can be resumed.
      children(sessions).map(_.getFileName.toString.take(5)) shouldBe Vector("sync-")
      fileNames(dataRoot).intersect(Set("results.jsonl.gz", "unit.json", "session.json")) shouldBe Set.empty
      children(reportRoot) shouldBe Vector.empty
      children(staging) shouldBe Vector.empty
    }

    "pull nothing for an hour that is already local" in {
      val before = manifest

      sync(from = hour, to = hour.next) shouldBe Right(())

      manifest shouldBe before
      children(sessions).size shouldBe 1
    }

    "name the hour that could not be pulled, with the log of its worker, and keep what is local" in {
      val before = manifest
      // Made-up disk problem: a file lies where the store keeps the packs of the next day.
      Files.createFile(store.resolve(hour.next.datadate))

      val ended = sync(from = hour, to = hour.next.next)

      val log = children(sessions)
        .map(_.resolve("units").resolve(hour.next.key).resolve("sync.log"))
        .find(Files.exists(_))
        .get
      ended shouldBe Left(
        ReplayError.Io(
          s"1 hours could not be pulled: ${hour.next.key} (the sync worker exited with code 12, see $log)"
        )
      )
      manifest shouldBe before
      children(staging) shouldBe Vector.empty
    }

    "show the progress of the pull on the live panel, keep its lines in the file of the session, warn about an " +
      "hour that stalls, and say when it moves again" in {
        // A window and a store of its own, and a stand-in warehouse that takes real time: 120 ms for every run.
        // It holds the first hour for 5 seconds after its first batch. Progress is read every second, and an hour
        // is stalled after 2 seconds. Gradle is quiet and has the plain console, so the panel has the terminal.
        val ownRoot = Files.createTempDirectory("replay-sync-command-spec-progress")
        val quiet = HourId.parse("2026112709").toOption.get
        val runs = SyntheticRunSource.runsIn(hour = quiet, replaySettings = settings)
        val arguments = Seq(
          "--agent=fixture",
          s"--dataRoot=$ownRoot",
          s"--reportRoot=$reportRoot",
          s"--from=${quiet.key}",
          s"--to=${quiet.next.next.key}",
          "--mock.runsPerHour=60",
          "--mock.payloadKb=1",
          "--batchSize=8",
          "--warehouseQueries=2",
          "--progressSeconds=1",
          "--stalledAfterSeconds=2",
          "--progress.workerIntervalMs=100",
          "--mock.sourceModel.timeScale=1",
          "--mock.sourceModel.fixedMs=100",
          "--mock.sourceModel.perRunMs=120",
          "--mock.sourceModel.countMs=1",
          s"--mock.sourceModel.stallHour=${quiet.key}",
          "--mock.sourceModel.stallAfterRuns=8",
          "--mock.sourceModel.stallSeconds=5",
          "--progress.panelIntervalMs=500",
          "--gradleConsole=Plain",
          "--gradleLogLevel=QUIET"
        )

        // The frames go to the error stream. The lines of the tool are not in it here: java.util.logging keeps the
        // stream that the JVM began with.
        val terminal = new ByteArrayOutputStream()
        val ended = Console.withErr(new PrintStream(terminal, true, StandardCharsets.UTF_8)) {
          Bootstrap.run(arguments = arguments, command = classOf[ReplaySyncCommand])
        }
        val logFile = children(ownRoot.resolve("sessions")).map(_.resolve("console.log")).head
        // "22:15:04 WARNING hour 2026112709 pull STALLED": the time, the level, then what the tool says.
        val lines = Files.readAllLines(logFile).asScala.toVector.collect { case SessionLine(level, said) =>
          Level.parse(level) -> said
        }

        val warning = Level.WARNING -> (s"hour ${quiet.key} pull STALLED · no new data for 2 s at 8 of $runs runs · " +
          "the worker answers, the warehouse sends nothing · the tool keeps waiting")
        // How long the hour was silent before the read that saw it move depends on the machine.
        val movesAgain = lines.indexWhere { case (level, line) =>
          level == Level.INFO && line.startsWith(s"hour ${quiet.key} pull moves again after ")
        }

        ended shouldBe Right(())
        lines should contain(warning)
        movesAgain should be > lines.indexOf(warning)
        lines.map(_._2).filter(_.contains(" pulled (")).map(_.takeWhile(_ != '·').trim).toSet shouldBe
          Set(s"hour ${quiet.key} pulled (2/2)", s"hour ${quiet.next.key} pulled (1/2)")
        lines.map(_._2.take(12)).toSet should contain allOf ("pulling     ", "in flight   ")
        // The file has every line of the command: from its first, which was printed before the session had a folder,
        // to its last. The panel had the terminal, so no line says how to get it, and one says where the lines are.
        lines.map(_._2.take(12)).distinct.filterNot(_.startsWith("hour ")) shouldBe
          Vector("sync        ", "pulling     ", "in flight   ", "lines       ", "synced      ")
        lines should contain(Level.INFO -> s"lines       the lines of this session are in $logFile")
        // The terminal: it is emptied once, and then every screen is drawn in place. Nothing in it ends a line.
        val drawn = terminal.toString(StandardCharsets.UTF_8)
        val screens = drawn.split(Top, -1).toVector
        val total = runs + SyntheticRunSource.runsIn(hour = quiet.next, replaySettings = settings)
        val last = screens.last.split(NextLine, -1).toVector
        screens.head shouldBe Clear
        screens.size should be > 5
        drawn should not include "\n"
        last.last shouldBe ClearBelow
        val screen = last.dropRight(1).map(_.stripSuffix(ClearLine))
        screen.head should startWith(s"session sync-")
        screen.head should include(s" · ${quiet.key} to ${quiet.next.next.key} (2 hours) ")
        screen.slice(2, 4) shouldBe Vector(
          "pulling     [####################] 100%   done",
          s"            2 of 2 hours · $total of $total runs (100%) · 0.0 GB of rows"
        )
        screen.dropRight(2).takeRight(3) shouldBe Vector(
          "hours       00     06     12     18",
          "20261127" + " " * 14 + "##",
          "            # in the store   p pulling   . waiting   ! stalled   x failed"
        )
        screen.last should startWith("ended       ")
        // A screen of the time when the first hour was held says so.
        screens.exists(_.contains("STALLED")) shouldBe true
        Vector(quiet, quiet.next).map { pulled =>
          Files.isRegularFile(
            ownRoot.resolve("store").resolve("fixture").resolve(pulled.datadate).resolve(pulled.key.drop(8))
              .resolve("manifest.json")
          )
        } shouldBe Vector(true, true)
      }

    "stop before it pulls when the warehouse refuses to count the runs" in {
      sync(from = hour.previous, to = hour, more = Seq("--mock.sourceModel.maxConcurrentQueries=0")) shouldBe Left(
        ReplayError.Io("stand-in warehouse refused the query: 1 concurrent queries, the cap is 0")
      )

      Files.exists(store.resolve("20261127").resolve("22")) shouldBe false
    }

    "refuse to start without a window" in {
      Bootstrap.run(arguments = roots, command = classOf[ReplaySyncCommand]) shouldBe Left(
        ReplayError.Setup("give either -Preplay.days=N or -Preplay.from=yyyyMMddHH with -Preplay.to=yyyyMMddHH")
      )
    }
  }
}

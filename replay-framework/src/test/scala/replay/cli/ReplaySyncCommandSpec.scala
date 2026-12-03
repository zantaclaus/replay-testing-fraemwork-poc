package replay.cli

import io.circe.jawn.decode
import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Level
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestLog
import replay.TestSettings
import replay.mock.SyntheticRunSource
import replay.model.HourId
import replay.model.ReplayError
import replay.session.ProgressReporter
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

    "show the progress of the pull, warn about an hour that stalls, and say when it moves again" in {
      // A window and a store of its own, and a stand-in warehouse that takes real time: 120 ms for every run.
      // It holds the first hour for 5 seconds after its first batch. Progress is read every second, and an hour
      // is stalled after 2 seconds.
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
        "--mock.sourceModel.stallSeconds=5"
      )

      val (ended, lines) = TestLog.of(classOf[ProgressReporter]) {
        Bootstrap.run(arguments = arguments, command = classOf[ReplaySyncCommand])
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
      // The live panel: the console says first how to start it, and the session folder holds its last screen.
      val total = runs + SyntheticRunSource.runsIn(hour = quiet.next, replaySettings = settings)
      val screen = children(ownRoot.resolve("sessions")).map(_.resolve("panel.txt")).flatMap { file =>
        Files.readAllLines(file).asScala.toVector
      }
      lines.head shouldBe Level.INFO ->
        s"live panel  ./gradlew -q --console=plain replayWatch -Preplay.agent=fixture -Preplay.dataRoot=$ownRoot"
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

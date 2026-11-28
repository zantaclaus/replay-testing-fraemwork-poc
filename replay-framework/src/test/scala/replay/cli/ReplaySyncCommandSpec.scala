package replay.cli

import io.circe.jawn.decode
import java.nio.file.Files
import java.nio.file.Path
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

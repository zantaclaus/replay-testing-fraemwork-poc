package replay.store

import io.circe.literal.JsonStringContext
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.model.HourId
import replay.model.RecordedRun
import replay.model.ReplayError
import scala.collection.mutable
import scala.jdk.CollectionConverters._
import scala.util.Using

class PackWriterSpec extends AnyWordSpec with Matchers {

  import PackWriterSpec.Outcome

  private val hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 10)
  private val session = "spec"
  private val stats = SyncStats(rawBytes = 900, queries = 2, syncMs = 15)
  // Where the files of the hour are while the pack is built, and where they are once it is finished.
  private val stagingFiles = Vector("staging/spec/2026112810/runs.idx", "staging/spec/2026112810/runs.jsonl.gz")
  private val packFiles = Vector(
    "store/agent-a/20261128/10/manifest.json",
    "store/agent-a/20261128/10/runs.idx",
    "store/agent-a/20261128/10/runs.jsonl.gz"
  )

  private def recorded(runId: String): RecordedRun =
    RecordedRun(runId = runId, hour = hour, tenantId = 7, subjectId = None, items = Vector.empty, calls = Vector.empty)

  // The manifest of a pack written with `stats`. The time of writing comes from the clock, so the specs blank it.
  private def manifestOf(runs: Long, packBytes: Long): PackManifest =
    PackManifest(
      schemaVersion = 1,
      agent = "agent-a",
      hour = "2026112810",
      runs = runs,
      rawBytes = 900,
      packBytes = packBytes,
      queries = 2,
      syncMs = 15,
      createdAt = ""
    )

  private final class Fixture {
    val dataRoot: Path = Files.createTempDirectory("replay-pack-writer-spec")
    private val settings = TestSettings.load(Map("dataRoot" -> dataRoot.toString))
    private val adapter = mock(classOf[ReplayAdapter])
    doReturn("agent-a").when(adapter).name
    private val gzipMembers = new GzipMembers(settings)
    val layout = new DataLayout(replaySettings = settings, replayAdapter = adapter)
    val writer = new PackWriter(dataLayout = layout, replayAdapter = adapter)
    val reader = new PackReader()
    val staging: Path = layout.stagingDirectory(session = session, hour = hour)
    val target: Path = layout.packDirectory(hour)

    // One line of the runs file: the run that `recorded` describes, compressed.
    def line(runId: String): Array[Byte] = {
      val text =
        json"""{"runId": $runId, "hour": "2026112810", "tenantId": 7, "subjectId": null, "items": [], "calls": []}"""
      gzipMembers.member(s"${text.noSpaces}\n".getBytes(StandardCharsets.UTF_8))
    }

    def start(): Either[ReplayError, Unit] = writer.start(hour = hour, session = session, target = target)

    def append(runIds: Vector[String]): Vector[Either[ReplayError, Unit]] =
      runIds.map(runId => writer.append(runId = runId, line = line(runId)))

    // Every file under the data root, as a path from the data root.
    def files: Vector[String] =
      Using.resource(Files.walk(dataRoot))(_.iterator().asScala.toVector)
        .filter(Files.isRegularFile(_))
        .map(file => dataRoot.relativize(file).iterator().asScala.mkString("/"))
        .sorted

    def read(wanted: PackEntry => Boolean): Outcome = {
      val handled = mutable.Buffer.empty[Either[BadRecord, RecordedRun]]
      val count = reader.read(pack = target, wanted = wanted)(handled += _)
      Outcome(count = count, handled = handled.toVector)
    }
  }

  "PackWriter" should {
    "write a pack that the reader gives back run for run" in {
      val fixture = new Fixture
      val lengths = Vector("r-1", "r-2", "r-3").map(runId => fixture.line(runId).length)

      fixture.start() shouldBe Right(())
      fixture.append(Vector("r-1", "r-2", "r-3")) shouldBe Vector(Right(()), Right(()), Right(()))
      val written = fixture.writer.finish(stats)

      written.map(_.copy(createdAt = "")) shouldBe Right(manifestOf(runs = 3, packBytes = lengths.sum.toLong))
      fixture.reader.manifest(fixture.target) shouldBe written
      fixture.reader.entries(fixture.target) shouldBe Right(
        Vector(
          PackEntry(runId = "r-1", offset = 0L, length = lengths(0)),
          PackEntry(runId = "r-2", offset = lengths(0).toLong, length = lengths(1)),
          PackEntry(runId = "r-3", offset = lengths(0).toLong + lengths(1), length = lengths(2))
        )
      )
      fixture.read(wanted = _ => true) shouldBe Outcome(
        count = Right(3L),
        handled = Vector(Right(recorded("r-1")), Right(recorded("r-2")), Right(recorded("r-3")))
      )
    }

    "write a pack from which the reader takes single runs by id" in {
      val fixture = new Fixture
      fixture.start()
      fixture.append(Vector("r-1", "r-2", "r-3", "r-4"))
      fixture.writer.finish(stats)

      fixture.read(wanted = entry => Set("r-3", "r-1").contains(entry.runId)) shouldBe Outcome(
        count = Right(2L),
        handled = Vector(Right(recorded("r-1")), Right(recorded("r-3")))
      )
    }

    "keep the pack in staging, without a manifest, until it is finished" in {
      val fixture = new Fixture
      fixture.start()
      fixture.append(Vector("r-1", "r-2"))
      val building = fixture.files
      val existsWhileBuilding = fixture.reader.exists(fixture.target)
      fixture.writer.finish(stats)

      building shouldBe stagingFiles
      fixture.files shouldBe packFiles
      Vector(existsWhileBuilding, fixture.reader.exists(fixture.target)) shouldBe Vector(false, true)
      Files.exists(fixture.staging) shouldBe false
    }

    "write the manifest when the runs file is complete on disk" in {
      val fixture = new Fixture
      fixture.start()
      fixture.append(Vector("r-1", "r-2"))
      val written = fixture.writer.finish(stats)

      written.map(_.copy(createdAt = "")) shouldBe
        Right(manifestOf(runs = 2, packBytes = Files.size(fixture.target.resolve(DataLayout.RunsFile))))
    }

    "write an empty pack for an hour without runs" in {
      val fixture = new Fixture
      fixture.start()
      val written = fixture.writer.finish(stats)

      written.map(_.copy(createdAt = "")) shouldBe Right(manifestOf(runs = 0, packBytes = 0))
      fixture.files shouldBe packFiles
      fixture.read(wanted = _ => true) shouldBe Outcome(count = Right(0L), handled = Vector.empty)
    }

    "replace the pack that is already at the target" in {
      val fixture = new Fixture
      fixture.start()
      fixture.append(Vector("r-1", "r-2", "r-3"))
      fixture.writer.finish(stats)
      Files.writeString(fixture.target.resolve("left-over.txt"), "from an older pack")

      fixture.start()
      fixture.append(Vector("r-9"))
      fixture.writer.finish(stats).map(_.copy(createdAt = "")) shouldBe
        Right(manifestOf(runs = 1, packBytes = fixture.line("r-9").length.toLong))

      fixture.files shouldBe packFiles
      fixture.read(wanted = _ => true) shouldBe Outcome(count = Right(1L), handled = Vector(Right(recorded("r-9"))))
    }

    "clear what an earlier attempt left in the staging folder of the same hour" in {
      val fixture = new Fixture
      Files.createDirectories(fixture.staging)
      Files.writeString(fixture.staging.resolve(DataLayout.ManifestFile), "{}")
      Files.writeString(fixture.staging.resolve(DataLayout.IndexFile), "r-0\t0\t10\n")

      fixture.start() shouldBe Right(())
      fixture.append(Vector("r-1"))
      val building = fixture.files
      fixture.writer.finish(stats)

      building shouldBe stagingFiles
      fixture.reader.entries(fixture.target) shouldBe Right(
        Vector(PackEntry(runId = "r-1", offset = 0L, length = fixture.line("r-1").length))
      )
    }

    "leave nothing behind after abort" in {
      val fixture = new Fixture
      fixture.start()
      fixture.append(Vector("r-1", "r-2"))

      fixture.writer.abort()

      fixture.files shouldBe Vector.empty
      Vector(Files.exists(fixture.staging), Files.exists(fixture.target)) shouldBe Vector(false, false)
      fixture.writer.finish(stats) shouldBe Left(ReplayError.Fatal("no pack is open"))
    }

    "do nothing on abort when no pack is open" in {
      val fixture = new Fixture
      fixture.start()
      fixture.append(Vector("r-1"))
      fixture.writer.finish(stats)

      fixture.writer.abort()
      fixture.writer.abort()

      fixture.files shouldBe packFiles
    }

    "refuse to write to a pack that was never opened, instead of dropping the run" in {
      val fixture = new Fixture

      fixture.append(Vector("r-1")) shouldBe Vector(Left(ReplayError.Fatal("no pack is open")))
      fixture.files shouldBe Vector.empty
    }

    "give up a pack that is still open when another one is started, and leave nothing of it behind" in {
      val fixture = new Fixture
      fixture.start()
      fixture.append(Vector("r-1", "r-2"))

      fixture.writer.start(
        hour = hour.next,
        session = session,
        target = fixture.layout.packDirectory(hour.next)
      ) shouldBe
        Right(())

      Files.exists(fixture.staging) shouldBe false
      fixture.writer.finish(stats).map(manifest => (manifest.hour, manifest.runs)) shouldBe Right((hour.next.key, 0L))
      Files.exists(fixture.target) shouldBe false
    }

    "refuse to finish a pack that was never opened" in {
      val fixture = new Fixture

      fixture.writer.finish(stats) shouldBe Left(ReplayError.Fatal("no pack is open"))
      fixture.files shouldBe Vector.empty
    }

    "say why a pack cannot be opened" in {
      val fixture = new Fixture
      // A plain file where the staging folder of the session should be.
      val blocked = fixture.staging.getParent
      Files.createDirectories(blocked.getParent)
      Files.writeString(blocked, "not a folder")

      fixture.start() match {
        case Left(error: ReplayError.Io) =>
          // The message ends with the operating system's own wording, which differs from system to system.
          error.message should startWith(
            s"cannot open the pack: java.nio.file.FileSystemException: ${fixture.staging}"
          )
        case other => fail(s"expected an I/O error, got $other")
      }
    }

    "say why a pack cannot be finished, and still leave nothing behind after abort" in {
      val fixture = new Fixture
      // A plain file where the folder of the day should be, so the pack cannot move into the store.
      val blocked = fixture.target.getParent
      Files.createDirectories(blocked.getParent)
      Files.writeString(blocked, "not a folder")
      fixture.start()
      fixture.append(Vector("r-1"))

      fixture.writer.finish(stats) shouldBe Left(
        ReplayError.Io(s"cannot finish the pack: java.nio.file.FileAlreadyExistsException: $blocked")
      )
      fixture.writer.abort()
      fixture.files shouldBe Vector("store/agent-a/20261128")
    }

    "delete a folder with everything in it, and ignore a folder that is not there" in {
      val root = Files.createTempDirectory("replay-pack-writer-spec-tree")
      val tree = root.resolve("tree")
      Files.createDirectories(tree.resolve("a").resolve("b"))
      Files.writeString(tree.resolve("a").resolve("b").resolve("deep.txt"), "deep")
      Files.writeString(tree.resolve("top.txt"), "top")

      PackWriter.deleteTree(tree)
      PackWriter.deleteTree(tree)

      Vector(Files.exists(tree), Files.exists(root)) shouldBe Vector(false, true)
    }
  }
}

object PackWriterSpec {

  // What one call of the reader's `read` gave: its result, and every record it handed over, in order.
  private final case class Outcome(
      count: Either[ReplayError, Long],
      handled: Vector[Either[BadRecord, RecordedRun]]
  )
}

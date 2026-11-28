package replay.store

import io.circe.literal.JsonStringContext
import io.circe.syntax.EncoderOps
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.time.LocalDate
import java.util.zip.GZIPOutputStream
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.HourId
import replay.model.NoPrint
import replay.model.RecordedCall
import replay.model.RecordedRun
import replay.model.ReplayError
import replay.model.WorkItemRecord
import scala.collection.mutable
import scala.util.Using

class PackReaderSpec extends AnyWordSpec with Matchers {

  import PackReaderSpec.Outcome

  private val hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 10)
  private val manifest = PackManifest(
    schemaVersion = PackManifest.SchemaVersion,
    agent = "agent-a",
    hour = hour.key,
    runs = 3,
    rawBytes = 900,
    packBytes = 300,
    queries = 2,
    syncMs = 15,
    createdAt = "2026-11-28T11:00:00Z"
  )

  private def gzip(text: String): Array[Byte] = {
    val bytes = new ByteArrayOutputStream
    Using.resource(new GZIPOutputStream(bytes))(_.write(text.getBytes(StandardCharsets.UTF_8)))
    bytes.toByteArray
  }

  // One line of the runs file, as plain text. `recorded` is the same run as the reader must give it back.
  private def line(runId: String): String =
    json"""{
      "runId": $runId,
      "hour": "2026112810",
      "tenantId": 7,
      "subjectId": 555,
      "items": [
        {"workItemId": 9, "stateId": 20, "createdAt": "2026-11-28T10:00:01Z", "input": {"item": 9}, "output": null},
        {"workItemId": 2, "stateId": 21, "createdAt": "2026-11-28T10:00:02Z", "input": null, "output": {"item": 2}}
      ],
      "calls": [
        {
          "dependency": "quota",
          "method": "check",
          "createdAt": "2026-11-28T10:00:03Z",
          "error": null,
          "request": {"run": $runId},
          "response": {"ok": true}
        },
        {
          "dependency": "quota",
          "method": "reserve",
          "createdAt": "2026-11-28T10:00:04Z",
          "error": "quota is down",
          "request": {"units": 3},
          "response": null
        }
      ]
    }""".noSpaces + "\n"

  private def recorded(runId: String): RecordedRun =
    RecordedRun(
      runId = runId,
      hour = hour,
      tenantId = 7,
      subjectId = Some(NoPrint(555L)),
      items = Vector(
        WorkItemRecord(
          workItemId = 9L,
          stateId = 20,
          createdAt = Instant.parse("2026-11-28T10:00:01Z"),
          input = Some(json"""{"item": 9}"""),
          output = None
        ),
        WorkItemRecord(
          workItemId = 2L,
          stateId = 21,
          createdAt = Instant.parse("2026-11-28T10:00:02Z"),
          input = None,
          output = Some(json"""{"item": 2}""")
        )
      ),
      calls = Vector(
        RecordedCall(
          dependency = "quota",
          method = "check",
          createdAt = Instant.parse("2026-11-28T10:00:03Z"),
          request = json"""{"run": $runId}""",
          response = Some(json"""{"ok": true}"""),
          error = None
        ),
        RecordedCall(
          dependency = "quota",
          method = "reserve",
          createdAt = Instant.parse("2026-11-28T10:00:04Z"),
          request = json"""{"units": 3}""",
          response = None,
          error = Some("quota is down")
        )
      )
    )

  private final class Fixture {
    // The folder name of a pack is its hour of the day. It shows up in every error message.
    val pack: Path = Files.createDirectories(Files.createTempDirectory("replay-pack-reader-spec").resolve("10"))
    val reader = new PackReader()

    def path(file: String): Path = pack.resolve(file)

    def writeManifest(text: String): Unit = {
      Files.writeString(path(DataLayout.ManifestFile), text)
      ()
    }

    // A complete pack: every record is the compressed bytes of one run, in this order.
    def write(records: Vector[(String, Array[Byte])]): Unit = {
      val offsets = records.scanLeft(0L) { case (offset, (_, bytes)) => offset + bytes.length }
      val index = records.zip(offsets).map { case ((runId, bytes), offset) => s"$runId\t$offset\t${bytes.length}\n" }
      Files.write(path(DataLayout.RunsFile), records.flatMap { case (_, bytes) => bytes }.toArray)
      Files.writeString(path(DataLayout.IndexFile), index.mkString)
      writeManifest(manifest.asJson.spaces2)
    }

    def writeRuns(runIds: Vector[String]): Unit = write(runIds.map(runId => runId -> gzip(line(runId))))

    def read(wanted: PackEntry => Boolean): Outcome = {
      val handled = mutable.Buffer.empty[Either[BadRecord, RecordedRun]]
      val count = reader.read(pack = pack, wanted = wanted)(handled += _)
      Outcome(count = count, handled = handled.toVector)
    }
  }

  "PackReader" should {
    "say that a pack exists only when its manifest is there" in {
      val fixture = new Fixture
      Files.write(fixture.path(DataLayout.RunsFile), gzip(line("r-1")))
      val before = fixture.reader.exists(fixture.pack)
      fixture.writeManifest(manifest.asJson.spaces2)

      Vector(before, fixture.reader.exists(fixture.pack)) shouldBe Vector(false, true)
    }

    "read the manifest" in {
      val fixture = new Fixture
      fixture.writeManifest(manifest.asJson.spaces2)

      fixture.reader.manifest(fixture.pack) shouldBe Right(manifest)
    }

    "refuse a pack without a manifest, and name the file it misses" in {
      val fixture = new Fixture
      val missing = s"java.nio.file.NoSuchFileException: ${fixture.path(DataLayout.ManifestFile)}"

      fixture.reader.manifest(fixture.pack) shouldBe
        Left(ReplayError.Io(s"bad pack 10: no readable manifest ($missing)"))
    }

    "refuse a manifest that is not a manifest" in {
      val fixture = new Fixture
      fixture.writeManifest("""{"agent":"agent-a"}""")

      fixture.reader.manifest(fixture.pack) shouldBe
        Left(ReplayError.Io(
          "bad pack 10: no readable manifest (DecodingFailure at .schemaVersion: Missing required field)"
        ))
    }

    "refuse a manifest of another schema version" in {
      val fixture = new Fixture
      fixture.writeManifest(manifest.copy(schemaVersion = 2).asJson.spaces2)

      fixture.reader.manifest(fixture.pack) shouldBe Left(ReplayError.Io("bad pack 10: schema version 2"))
    }

    "read the index: the run id, the offset and the length of every record" in {
      val fixture = new Fixture
      Files.writeString(fixture.path(DataLayout.IndexFile), "r-1\t0\t120\nr-2\t120\t95\nr-3\t215\t3000000\n")

      fixture.reader.entries(fixture.pack) shouldBe Right(
        Vector(
          PackEntry(runId = "r-1", offset = 0L, length = 120),
          PackEntry(runId = "r-2", offset = 120L, length = 95),
          PackEntry(runId = "r-3", offset = 215L, length = 3000000)
        )
      )
    }

    "refuse a pack without an index" in {
      val fixture = new Fixture
      val missing = s"java.nio.file.NoSuchFileException: ${fixture.path(DataLayout.IndexFile)}"

      fixture.reader.entries(fixture.pack) shouldBe Left(ReplayError.Io(s"bad pack 10: unreadable index ($missing)"))
    }

    "refuse an index with a line that is not an entry" in {
      val fixture = new Fixture
      Files.writeString(fixture.path(DataLayout.IndexFile), "r-1\t0\t120\nr-2\tsoon\t95\n")

      fixture.reader.entries(fixture.pack) shouldBe Left(
        ReplayError.Io("""bad pack 10: unreadable index (java.lang.NumberFormatException: For input string: "soon")""")
      )
    }

    "read every run, in the order of the index" in {
      val fixture = new Fixture
      fixture.writeRuns(Vector("r-1", "r-2", "r-3"))

      fixture.read(wanted = _ => true) shouldBe Outcome(
        count = Right(3L),
        handled = Vector(Right(recorded("r-1")), Right(recorded("r-2")), Right(recorded("r-3")))
      )
    }

    "read single runs by id and leave the others alone" in {
      val fixture = new Fixture
      fixture.writeRuns(Vector("r-1", "r-2", "r-3", "r-4"))

      fixture.read(wanted = entry => Set("r-4", "r-2").contains(entry.runId)) shouldBe Outcome(
        count = Right(2L),
        handled = Vector(Right(recorded("r-2")), Right(recorded("r-4")))
      )
    }

    "read nothing when no run is wanted" in {
      val fixture = new Fixture
      fixture.writeRuns(Vector("r-1", "r-2"))

      fixture.read(wanted = _.runId == "r-9") shouldBe Outcome(count = Right(0L), handled = Vector.empty)
    }

    "read a run whose line is made of several gzip members" in {
      val fixture = new Fixture
      val (head, tail) = line("r-2").splitAt(40)
      fixture.write(Vector("r-1" -> gzip(line("r-1")), "r-2" -> (gzip(head) ++ gzip(tail)), "r-3" -> gzip(line("r-3"))))

      fixture.read(wanted = _ => true) shouldBe Outcome(
        count = Right(3L),
        handled = Vector(Right(recorded("r-1")), Right(recorded("r-2")), Right(recorded("r-3")))
      )
    }

    "read a run that has no subject, no work items and no calls" in {
      val fixture = new Fixture
      val bare = """{"runId":"r-1","hour":"2026112810","tenantId":0,"subjectId":null,"items":[],"calls":[]}"""
      fixture.write(Vector("r-1" -> gzip(s"$bare\n")))

      fixture.read(wanted = _ => true) shouldBe Outcome(
        count = Right(1L),
        handled = Vector(
          Right(
            RecordedRun(
              runId = "r-1",
              hour = hour,
              tenantId = 0,
              subjectId = None,
              items = Vector.empty,
              calls = Vector.empty
            )
          )
        )
      )
    }

    "report a record it cannot read under its run id, and still read the records after it" in {
      val fixture = new Fixture
      val wrongHour = """{"runId":"r-4","hour":"2026","tenantId":7,"subjectId":null,"items":[],"calls":[]}"""
      fixture.write(
        Vector(
          "r-1" -> gzip(line("r-1")),
          "r-2" -> "these bytes are not gzip".getBytes(StandardCharsets.UTF_8),
          "r-3" -> gzip("<not JSON>\n"),
          "r-4" -> gzip(s"$wrongHour\n"),
          "r-5" -> gzip(line("r-5"))
        )
      )

      fixture.read(wanted = _ => true) shouldBe Outcome(
        count = Right(5L),
        handled = Vector(
          Right(recorded("r-1")),
          Left(BadRecord(runId = "r-2", detail = "unreadable record: java.util.zip.ZipException: Not in GZIP format")),
          Left(
            BadRecord(
              runId = "r-3",
              detail = "record is not JSON: expected json value got '<not J...' (line 1, column 1)"
            )
          ),
          Left(
            BadRecord(
              runId = "r-4",
              detail = "record has the wrong shape: '2026' is not an hour (expected yyyyMMddHH)"
            )
          ),
          Right(recorded("r-5"))
        )
      )
    }

    "report the record that a cut-off runs file no longer holds" in {
      val fixture = new Fixture
      fixture.writeRuns(Vector("r-1", "r-2"))
      val runs = Files.readAllBytes(fixture.path(DataLayout.RunsFile))
      Files.write(fixture.path(DataLayout.RunsFile), runs.dropRight(10))

      fixture.read(wanted = _ => true) shouldBe Outcome(
        count = Right(2L),
        handled = Vector(
          Right(recorded("r-1")),
          Left(BadRecord(runId = "r-2", detail = "unreadable record: the index points outside the runs file"))
        )
      )
    }

    "report a record whose index line holds a huge length, instead of asking for that much memory" in {
      val fixture = new Fixture
      fixture.writeRuns(Vector("r-1"))
      Files.writeString(fixture.path(DataLayout.IndexFile), s"r-9\t0\t${Int.MaxValue}\n", StandardOpenOption.APPEND)

      fixture.read(wanted = _ => true) shouldBe Outcome(
        count = Right(2L),
        handled = Vector(
          Right(recorded("r-1")),
          Left(BadRecord(runId = "r-9", detail = "unreadable record: the index points outside the runs file"))
        )
      )
    }

    "pass on what the caller's handler throws, because the pack is not bad" in {
      val fixture = new Fixture
      fixture.writeRuns(Vector("r-1", "r-2"))

      val thrown = intercept[IllegalStateException] {
        fixture.reader.read(pack = fixture.pack, wanted = _ => true) { _ =>
          throw new IllegalStateException("a made-up failure of the caller")
        }
      }

      thrown.getMessage shouldBe "a made-up failure of the caller"
    }

    "refuse to read runs from a pack without a manifest" in {
      val fixture = new Fixture
      fixture.writeRuns(Vector("r-1", "r-2"))
      Files.delete(fixture.path(DataLayout.ManifestFile))
      val missing = s"java.nio.file.NoSuchFileException: ${fixture.path(DataLayout.ManifestFile)}"

      fixture.read(wanted = _ => true) shouldBe Outcome(
        count = Left(ReplayError.Io(s"bad pack 10: no readable manifest ($missing)")),
        handled = Vector.empty
      )
    }

    "refuse to read runs from a pack without a runs file, and name the file it misses" in {
      val fixture = new Fixture
      fixture.writeRuns(Vector("r-1", "r-2"))
      Files.delete(fixture.path(DataLayout.RunsFile))

      fixture.read(wanted = _ => true) match {
        case Outcome(Left(error: ReplayError.Io), handled) =>
          // The message ends with the operating system's own wording, which differs from system to system.
          error.message should startWith(
            s"bad pack 10: java.io.FileNotFoundException: ${fixture.path(DataLayout.RunsFile)}"
          )
          handled shouldBe Vector.empty
        case other => fail(s"expected an I/O error, got $other")
      }
    }
  }
}

object PackReaderSpec {

  // What one call of `read` gave: its result, and every record it handed over, in order.
  private final case class Outcome(
      count: Either[ReplayError, Long],
      handled: Vector[Either[BadRecord, RecordedRun]]
  )
}

package replay.store

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.Decoder
import io.circe.HCursor
import io.circe.Json
import io.circe.jawn.decode
import io.circe.jawn.parseByteArray
import java.io.ByteArrayInputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.zip.GZIPInputStream
import replay.model.HourId
import replay.model.NoPrint
import replay.model.RecordedCall
import replay.model.RecordedRun
import replay.model.ReplayError
import replay.model.WorkItemRecord
import scala.jdk.CollectionConverters._
import scala.util.Try
import scala.util.Using

final case class PackEntry(
    runId: String,
    offset: Long,
    length: Int
)

// A record that cannot be read fails alone: the run is reported, and the next record is still found by its offset.
final case class BadRecord(
    runId: String,
    detail: String
)

@Singleton
class PackReader @Inject() () {

  import PackReader.runDecoder

  def exists(pack: Path): Boolean = Files.isRegularFile(pack.resolve(DataLayout.ManifestFile))

  def manifest(pack: Path): Either[ReplayError, PackManifest] =
    Try(Files.readString(pack.resolve(DataLayout.ManifestFile))).toEither.left
      .map(error => s"$error")
      .flatMap(text => decode[PackManifest](text).left.map(_.getMessage))
      .left
      .map(problem => ReplayError.Io(s"bad pack ${pack.getFileName}: no readable manifest ($problem)"))
      .flatMap { found =>
        if (found.schemaVersion == PackManifest.SchemaVersion) Right(found)
        else Left(ReplayError.Io(s"bad pack ${pack.getFileName}: schema version ${found.schemaVersion}"))
      }

  def entries(pack: Path): Either[ReplayError, Vector[PackEntry]] =
    Try {
      Files.readAllLines(pack.resolve(DataLayout.IndexFile)).asScala.toVector.map { line =>
        val Array(runId, offset, length) = line.split('\t')
        PackEntry(runId = runId, offset = offset.toLong, length = length.toInt)
      }
    }.toEither.left.map(error => ReplayError.Io(s"bad pack ${pack.getFileName}: unreadable index ($error)"))

  // Reads the wanted runs one at a time. Nothing but the current run is kept in memory.
  def read(pack: Path, wanted: PackEntry => Boolean)(
      handle: Either[BadRecord, RecordedRun] => Unit
  ): Either[ReplayError, Long] =
    for {
      _ <- manifest(pack)
      all <- entries(pack)
      file <- Try(new RandomAccessFile(pack.resolve(DataLayout.RunsFile).toFile, "r")).toEither.left
        .map(error => ReplayError.Io(s"bad pack ${pack.getFileName}: $error"))
    } yield
    // What `handle` throws is a failure of the caller, not of the pack: it is passed on as it is.
    Using.resource(file) { open =>
      val chosen = all.filter(wanted)
      chosen.foreach { entry =>
        handle(readOne(file = open, entry = entry).left.map(detail => BadRecord(runId = entry.runId, detail = detail)))
      }
      chosen.size.toLong
    }

  private def readOne(file: RandomAccessFile, entry: PackEntry): Either[String, RecordedRun] =
    bytesOf(file = file, entry = entry)
      .flatMap(bytes => parseByteArray(bytes).left.map(error => s"record is not JSON: ${error.message}"))
      .flatMap(json => json.as[RecordedRun].left.map(error => s"record has the wrong shape: ${error.message}"))

  // A damaged index must never make the reader ask for more memory than the file is long.
  private def bytesOf(file: RandomAccessFile, entry: PackEntry): Either[String, Array[Byte]] =
    if (entry.offset >= 0 && entry.length >= 0 && entry.offset + entry.length <= file.length())
      Try {
        val compressed = new Array[Byte](entry.length)
        file.seek(entry.offset)
        file.readFully(compressed)
        Using.resource(new GZIPInputStream(new ByteArrayInputStream(compressed), 64 * 1024))(_.readAllBytes())
      }.toEither.left.map(error => s"unreadable record: $error")
    else Left("unreadable record: the index points outside the runs file")
}

object PackReader {

  private implicit val hourDecoder: Decoder[HourId] = Decoder.decodeString.emap(HourId.parse)

  private implicit val callDecoder: Decoder[RecordedCall] = (cursor: HCursor) =>
    for {
      dependency <- cursor.get[String]("dependency")
      method <- cursor.get[String]("method")
      createdAt <- cursor.get[Instant]("createdAt")
      request <- cursor.get[Json]("request")
      response <- cursor.get[Option[Json]]("response")
      error <- cursor.get[Option[String]]("error")
    } yield RecordedCall(
      dependency = dependency,
      method = method,
      createdAt = createdAt,
      request = request,
      response = response,
      error = error
    )

  private implicit val itemDecoder: Decoder[WorkItemRecord] = (cursor: HCursor) =>
    for {
      workItemId <- cursor.get[Long]("workItemId")
      stateId <- cursor.get[Int]("stateId")
      createdAt <- cursor.get[Instant]("createdAt")
      input <- cursor.get[Option[Json]]("input")
      output <- cursor.get[Option[Json]]("output")
    } yield WorkItemRecord(
      workItemId = workItemId,
      stateId = stateId,
      createdAt = createdAt,
      input = input,
      output = output
    )

  private[store] implicit val runDecoder: Decoder[RecordedRun] = (cursor: HCursor) =>
    for {
      runId <- cursor.get[String]("runId")
      hour <- cursor.get[HourId]("hour")
      tenantId <- cursor.get[Int]("tenantId")
      subjectId <- cursor.get[Option[Long]]("subjectId")
      items <- cursor.get[Vector[WorkItemRecord]]("items")
      calls <- cursor.get[Vector[RecordedCall]]("calls")
    } yield RecordedRun(
      runId = runId,
      hour = hour,
      tenantId = tenantId,
      subjectId = subjectId.map(NoPrint(_)),
      items = items,
      calls = calls
    )
}

package replay.sync

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.Json
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import replay.adapter.ReplayAdapter
import replay.model.CallRow
import replay.model.HourId
import replay.model.NoPrint
import replay.model.ReplayError
import replay.model.RowKind
import replay.model.TaskRow
import replay.progress.WorkerProgress
import replay.source.RowSink
import replay.store.GzipMembers
import replay.store.PackWriter
import scala.collection.mutable

// Groups the rows of a fetch batch into recorded runs and appends each run to the pack as one line.
// Every payload is compressed the moment it arrives, so a batch in memory is about a sixth of its raw size (N3).
@Singleton
class PackAssembler @Inject() (
    replayAdapter: ReplayAdapter,
    gzipMembers: GzipMembers,
    packWriter: PackWriter,
    workerProgress: WorkerProgress
) extends RowSink {

  import PackAssembler.CallPiece
  import PackAssembler.TaskPiece
  import PackAssembler.WorkItem

  private final class Pieces {
    val tasks: mutable.Buffer[TaskPiece] = mutable.Buffer.empty
    val calls: mutable.Buffer[CallPiece] = mutable.Buffer.empty
  }

  private val pending = mutable.HashMap.empty[String, Pieces]
  private var hour: Option[HourId] = None
  private var raw = 0L

  def start(forHour: HourId): Unit = {
    hour = Some(forHour)
    pending.clear()
    raw = 0L
  }

  def rawBytes: Long = raw

  override def taskRow(row: TaskRow): Unit = {
    workerProgress.rowReceived()
    pending.getOrElseUpdate(row.runId, new Pieces).tasks += TaskPiece(
      workItemId = row.workItemId,
      stateId = row.stateId,
      kind = row.kind,
      createdAt = row.createdAt,
      tenantId = row.tenantId,
      subjectId = row.subjectId,
      payload = compress(row.payload)
    )
  }

  // The dependency table may spell the agent in another case, so its rows are matched without looking at case.
  override def callRow(row: CallRow): Unit = {
    workerProgress.rowReceived()
    if (row.agentName.equalsIgnoreCase(replayAdapter.dataConfig.dependencyAgentName))
      pending.getOrElseUpdate(row.runId, new Pieces).calls += CallPiece(
        dependency = row.dependency,
        method = row.method,
        createdAt = row.createdAt,
        error = row.error,
        request = compress(row.request),
        response = row.response.map(compress)
      )
  }

  override def batchDone(runIds: Vector[String]): Either[ReplayError, Unit] =
    runIds.foldLeft[Either[ReplayError, Unit]](Right(())) { (written, runId) =>
      written.flatMap { _ =>
        val pieces = pending.remove(runId).getOrElse(new Pieces)
        packWriter.append(runId = runId, line = line(runId = runId, pieces = pieces))
      }
    }.map(_ => workerProgress.runsWritten(runIds.size.toLong))

  private def compress(text: String): Array[Byte] = {
    val bytes = text.getBytes(StandardCharsets.UTF_8)
    raw += bytes.length
    workerProgress.bytesReceived(bytes.length.toLong)
    // JSON never has a raw line break inside a string, so replacing them keeps the JSON equal and the pack one line per run.
    bytes.indices.foreach(index => if (bytes(index) == '\n' || bytes(index) == '\r') bytes(index) = ' ')
    gzipMembers.member(bytes)
  }

  private def line(runId: String, pieces: Pieces): Array[Byte] = {
    val out = new ByteArrayOutputStream(64 * 1024)
    val glue = new StringBuilder

    def flush(): Unit = if (glue.nonEmpty) {
      out.write(gzipMembers.member(glue.toString.getBytes(StandardCharsets.UTF_8)))
      glue.clear()
    }
    def embed(member: Option[Array[Byte]]): Unit = member match {
      case Some(bytes) =>
        flush()
        out.write(bytes)
      case None => glue ++= "null"
    }

    val first = pieces.tasks.headOption
    val subject = first.filter(_ => replayAdapter.dataConfig.needsSubjectId).fold("null")(_.subjectId.reveal.toString)
    glue ++= s"""{"runId":${quote(runId)},"hour":"${hour.fold("")(_.key)}","tenantId":${first.fold(0)(_.tenantId)}"""
    glue ++= s""","subjectId":$subject,"items":["""
    workItems(pieces.tasks.toVector).zipWithIndex.foreach { case (item, position) =>
      val described = item.input.orElse(item.output)
      if (position > 0) glue ++= ","
      glue ++= s"""{"workItemId":${item.workItemId},"stateId":${described.fold(0)(_.stateId)}"""
      glue ++= s""","createdAt":"${described.fold(Instant.EPOCH)(_.createdAt)}","input":"""
      embed(item.input.map(_.payload))
      glue ++= ""","output":"""
      embed(item.output.map(_.payload))
      glue ++= "}"
    }
    glue ++= """],"calls":["""
    pieces.calls.sortBy(_.createdAt).zipWithIndex.foreach { case (call, position) =>
      if (position > 0) glue ++= ","
      glue ++= s"""{"dependency":${quote(call.dependency)},"method":${quote(call.method)}"""
      glue ++= s""","createdAt":"${call.createdAt}","error":${call.error.fold("null")(quote)},"request":"""
      embed(Some(call.request))
      glue ++= ""","response":"""
      embed(call.response)
      glue ++= "}"
    }
    glue ++= "]}\n"
    flush()
    out.toByteArray
  }

  // Work items keep the order in which the legacy agent received them (the time of the INPUT row).
  // The new path must see them in the same order, or the recorded calls would be answered out of turn.
  private def workItems(rows: Vector[TaskPiece]): Vector[WorkItem] =
    rows.groupBy(_.workItemId).toVector.map { case (workItemId, sameItem) =>
      WorkItem(
        workItemId = workItemId,
        input = sameItem.filter(_.kind == RowKind.Input).sortBy(_.createdAt).headOption,
        output = sameItem.filter(_.kind == RowKind.Output).sortBy(_.createdAt).headOption
      )
    }.sortBy(item => (item.input.orElse(item.output).fold(Instant.EPOCH)(_.createdAt), item.workItemId))

  private def quote(text: String): String = Json.fromString(text).noSpaces
}

object PackAssembler {

  private final case class WorkItem(
      workItemId: Long,
      input: Option[TaskPiece],
      output: Option[TaskPiece]
  )

  private final case class TaskPiece(
      workItemId: Long,
      stateId: Int,
      kind: RowKind,
      createdAt: Instant,
      tenantId: Int,
      subjectId: NoPrint[Long],
      payload: Array[Byte]
  )

  private final case class CallPiece(
      dependency: String,
      method: String,
      createdAt: Instant,
      error: Option[String],
      request: Array[Byte],
      response: Option[Array[Byte]]
  )
}

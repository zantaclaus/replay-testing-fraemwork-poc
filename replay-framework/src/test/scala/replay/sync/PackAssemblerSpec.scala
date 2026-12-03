package replay.sync

import io.circe.literal.JsonStringContext
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.{inOrder => callOrder}
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.DataConfig
import replay.adapter.ReplayAdapter
import replay.model.CallRow
import replay.model.HourId
import replay.model.NoPrint
import replay.model.RecordedCall
import replay.model.RecordedRun
import replay.model.RowKind
import replay.model.TaskRow
import replay.model.WorkItemRecord
import replay.progress.WorkerProgress
import replay.store.BadRecord
import replay.store.DataLayout
import replay.store.GzipMembers
import replay.store.PackReader
import replay.store.PackWriter
import replay.store.SyncStats
import scala.collection.mutable
import scala.jdk.CollectionConverters._

class PackAssemblerSpec extends AnyWordSpec with Matchers {

  private val hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 10)
  private val start = Instant.parse("2026-11-28T10:59:59Z")

  private def taskRow(runId: String, workItemId: Long, kind: RowKind, payload: String, at: Instant): TaskRow =
    TaskRow(
      runId = runId,
      workItemId = workItemId,
      agentName = "agent-a",
      stateId = 20,
      kind = kind,
      payload = payload,
      subjectId = NoPrint(555L),
      tenantId = 7,
      createdAt = at,
      partition = hour
    )

  private def callRow(runId: String, agentName: String, method: String, at: Instant): CallRow =
    CallRow(
      runId = runId,
      agentName = agentName,
      dependency = "quota",
      method = method,
      request = s"""{"method":"$method"}""",
      response = Some("""{"ok":true}"""),
      error = None,
      createdAt = at,
      partition = hour.next
    )

  "PackAssembler" should {
    "turn unordered rows into recorded runs that read back exactly" in {
      val settings = TestSettings.load(Map("dataRoot" -> Files.createTempDirectory("replay-pack-spec").toString))
      val adapter = mock(classOf[ReplayAdapter])
      doReturn("agent-a").when(adapter).name
      doReturn(
        DataConfig(
          agentName = "agent-a",
          selectingStateIds = Set(20),
          knownStateIds = Set(20),
          dependencyAgentName = "AGENT-A",
          needsSubjectId = true
        )
      ).when(adapter).dataConfig
      val layout = new DataLayout(settings, adapter)
      val writer = new PackWriter(layout, adapter)
      val progress = mock(classOf[WorkerProgress])
      val assembler = new PackAssembler(
        replayAdapter = adapter,
        gzipMembers = new GzipMembers(settings),
        packWriter = writer,
        workerProgress = progress
      )
      val pack = layout.packDirectory(hour)

      assembler.start(hour)
      writer.start(hour = hour, session = "spec", target = pack) shouldBe Right(())
      // Rows arrive in no useful order: calls before task rows, the second work item before the first.
      assembler.callRow(callRow(runId = "r-1", agentName = "AGENT-A", method = "second", at = start.plusMillis(20)))
      assembler.callRow(callRow(runId = "r-1", agentName = "agent-a", method = "first", at = start.plusMillis(10)))
      assembler.callRow(callRow(
        runId = "r-1",
        agentName = "another-agent",
        method = "foreign",
        at = start.plusMillis(15)
      ))
      assembler.taskRow(taskRow(
        runId = "r-1",
        workItemId = 2L,
        kind = RowKind.Input,
        payload = """{"item":2}""",
        at = start.plusMillis(1)
      ))
      assembler.taskRow(taskRow(
        runId = "r-1",
        workItemId = 9L,
        kind = RowKind.Output,
        payload = "{\n  \"item\": 9,\n  \"done\": true\n}",
        at = start.plusMillis(30)
      ))
      assembler.taskRow(taskRow(
        runId = "r-1",
        workItemId = 9L,
        kind = RowKind.Input,
        payload = """{"item":9}""",
        at = start
      ))
      assembler.taskRow(taskRow(
        runId = "r-2",
        workItemId = 4L,
        kind = RowKind.Input,
        payload = """{"item":4}""",
        at = start
      ))
      assembler.batchDone(Vector("r-1", "r-2", "r-3")) shouldBe Right(())
      val manifest = writer.finish(SyncStats(rawBytes = assembler.rawBytes, queries = 1, syncMs = 5))

      manifest.map(_.runs) shouldBe Right(3L)
      Files.exists(layout.stagingDirectory(session = "spec", hour = hour)) shouldBe false

      val read = mutable.Buffer.empty[Either[BadRecord, RecordedRun]]
      new PackReader().read(pack = pack, wanted = _ => true)(read += _) shouldBe Right(3L)
      read.toVector shouldBe Vector(
        Right(
          RecordedRun(
            runId = "r-1",
            hour = hour,
            tenantId = 7,
            subjectId = Some(NoPrint(555L)),
            items = Vector(
              WorkItemRecord(
                workItemId = 9L,
                stateId = 20,
                createdAt = start,
                input = Some(json"""{"item": 9}"""),
                output = Some(json"""{"item": 9, "done": true}""")
              ),
              WorkItemRecord(
                workItemId = 2L,
                stateId = 20,
                createdAt = start.plusMillis(1),
                input = Some(json"""{"item": 2}"""),
                output = None
              )
            ),
            calls = Vector(
              RecordedCall(
                dependency = "quota",
                method = "first",
                createdAt = start.plusMillis(10),
                request = json"""{"method": "first"}""",
                response = Some(json"""{"ok": true}"""),
                error = None
              ),
              RecordedCall(
                dependency = "quota",
                method = "second",
                createdAt = start.plusMillis(20),
                request = json"""{"method": "second"}""",
                response = Some(json"""{"ok": true}"""),
                error = None
              )
            )
          )
        ),
        Right(
          RecordedRun(
            runId = "r-2",
            hour = hour,
            tenantId = 7,
            subjectId = Some(NoPrint(555L)),
            items = Vector(WorkItemRecord(
              workItemId = 4L,
              stateId = 20,
              createdAt = start,
              input = Some(json"""{"item": 4}"""),
              output = None
            )),
            calls = Vector.empty
          )
        ),
        Right(RecordedRun(
          runId = "r-3",
          hour = hour,
          tenantId = 0,
          subjectId = None,
          items = Vector.empty,
          calls = Vector.empty
        ))
      )

      // Every row counts as received, the one of another agent too. Its bytes do not: they never reach the pack.
      // The runs count when their batch is written, and not before.
      val order = callOrder(progress)
      order.verify(progress, times(7)).rowReceived()
      order.verify(progress).runsWritten(3L)
      val received = ArgumentCaptor.forClass(classOf[Long])
      verify(progress, times(8)).bytesReceived(received.capture())
      received.getAllValues.asScala.toVector shouldBe Vector(19L, 11L, 18L, 11L, 10L, 31L, 10L, 10L)
      assembler.rawBytes shouldBe 120L
    }
  }
}

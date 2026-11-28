package replay.repository

import java.lang.{Boolean => JavaBoolean}
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.DataConfig
import replay.adapter.ReplayAdapter
import replay.model.CallRow
import replay.model.HourId
import replay.model.NoPrint
import replay.model.ReplayError
import replay.model.RowKind
import replay.model.TaskRow
import scala.collection.mutable

class JdbcWarehouseRepositorySpec extends AnyWordSpec with Matchers {

  // Midnight, so the hour before lies in another datadate.
  private val hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 0)

  private final class Fixture(needsSubjectId: Boolean) {
    val connection: Connection = mock(classOf[Connection])
    val statement: PreparedStatement = mock(classOf[PreparedStatement])
    val rows: ResultSet = mock(classOf[ResultSet])
    val connector: WarehouseConnector = mock(classOf[WarehouseConnector])
    val sql: ArgumentCaptor[String] = ArgumentCaptor.forClass(classOf[String])

    private val adapter = mock(classOf[ReplayAdapter])
    doReturn(
      DataConfig(
        agentName = "agent-a",
        selectingStateIds = Set(20, 10),
        knownStateIds = Set(10, 20, 21),
        dependencyAgentName = "AGENT-A",
        needsSubjectId = needsSubjectId
      )
    ).when(adapter).dataConfig
    doReturn(Right(connection)).when(connector).borrow()
    doReturn(statement).when(connection).prepareStatement(sql.capture())
    doReturn(rows).when(statement).executeQuery()

    val repository = new JdbcWarehouseRepository(TestSettings.load(), adapter, connector)

    def rowCount(count: Int): Unit = {
      val answers = Vector.fill(count)(JavaBoolean.TRUE) :+ JavaBoolean.FALSE
      doReturn(answers.head, answers.tail: _*).when(rows).next()
      ()
    }
  }

  private def at(time: String): Timestamp = Timestamp.valueOf(s"2026-11-$time")

  "JdbcWarehouseRepository" should {
    "list the runs whose first INPUT row falls in the hour, oldest first" in {
      val fixture = new Fixture(needsSubjectId = true)
      fixture.rowCount(5)
      doReturn("r-late", "r-two", "r-two", "r-before", "r-before").when(fixture.rows).getString(1)
      doReturn(at("28 00:59:59"), at("28 00:10:05"), at("28 00:10:00"), at("28 00:00:10"), at("27 23:59:50"))
        .when(fixture.rows)
        .getTimestamp(2)

      fixture.repository.runIds(hour) shouldBe Right(Vector("r-two", "r-late"))

      fixture.sql.getValue shouldBe "SELECT run_id, created_at FROM task_rows " +
        "WHERE ((datadate = ? AND hour = ?) OR (datadate = ? AND hour = ?)) " +
        "AND agent_name = ? AND kind = 'INPUT' AND state_id IN (?, ?)"
      verify(fixture.statement).setString(1, "20261127")
      verify(fixture.statement).setInt(2, 23)
      verify(fixture.statement).setString(3, "20261128")
      verify(fixture.statement).setInt(4, 0)
      verify(fixture.statement).setString(5, "agent-a")
      verify(fixture.statement).setInt(6, 10)
      verify(fixture.statement).setInt(7, 20)
      verify(fixture.statement).setFetchSize(Integer.MIN_VALUE)
      verify(fixture.connector).giveBack(fixture.connection, true)
    }

    "read task rows of the hour before, the hour and the hour after, and wrap the personal identifier" in {
      val fixture = new Fixture(needsSubjectId = true)
      fixture.rowCount(1)
      doReturn("r-1").when(fixture.rows).getString(1)
      doReturn(77L).when(fixture.rows).getLong(2)
      doReturn("agent-a").when(fixture.rows).getString(3)
      doReturn(20).when(fixture.rows).getInt(4)
      doReturn("OUTPUT").when(fixture.rows).getString(5)
      doReturn("""{"a":1}""").when(fixture.rows).getString(6)
      doReturn(555L).when(fixture.rows).getLong(7)
      doReturn(7).when(fixture.rows).getInt(8)
      doReturn(at("28 01:00:02")).when(fixture.rows).getTimestamp(9)
      doReturn("20261128").when(fixture.rows).getString(10)
      doReturn(1).when(fixture.rows).getInt(11)
      val read = mutable.Buffer.empty[TaskRow]

      fixture.repository.taskRows(hour = hour, runIds = Vector("r-1", "r-2"))(read += _) shouldBe Right(1L)

      read.toVector shouldBe Vector(
        TaskRow(
          runId = "r-1",
          workItemId = 77L,
          agentName = "agent-a",
          stateId = 20,
          kind = RowKind.Output,
          payload = """{"a":1}""",
          subjectId = NoPrint(555L),
          tenantId = 7,
          createdAt = Instant.parse("2026-11-28T01:00:02Z"),
          partition = hour.next
        )
      )
      fixture.sql.getValue shouldBe "SELECT run_id, work_item_id, agent_name, state_id, kind, payload, subject_id, " +
        "tenant_id, created_at, datadate, hour FROM task_rows " +
        "WHERE ((datadate = ? AND hour = ?) OR (datadate = ? AND hour = ?) OR (datadate = ? AND hour = ?)) " +
        "AND agent_name = ? AND run_id IN (?, ?)"
      verify(fixture.statement).setString(5, "20261128")
      verify(fixture.statement).setInt(6, 1)
      verify(fixture.statement).setString(7, "agent-a")
      verify(fixture.statement).setString(8, "r-1")
      verify(fixture.statement).setString(9, "r-2")
    }

    "refuse a task row of a kind it does not know, instead of reading it as an INPUT row" in {
      val fixture = new Fixture(needsSubjectId = true)
      fixture.rowCount(1)
      doReturn("r-7").when(fixture.rows).getString(1)
      doReturn("DRAFT").when(fixture.rows).getString(5)
      val read = mutable.Buffer.empty[TaskRow]

      fixture.repository.taskRows(hour = hour, runIds = Vector("r-7"))(read += _) shouldBe Left(
        ReplayError.Io(s"the task table of hour ${hour.key} cannot be read: unknown row kind 'DRAFT' in run r-7")
      )
      read.toVector shouldBe Vector.empty
    }

    "not ask the warehouse for the personal identifier when the adapter does not need it" in {
      val fixture = new Fixture(needsSubjectId = false)
      fixture.rowCount(0)

      fixture.repository.taskRows(hour = hour, runIds = Vector("r-1"))(_ => ()) shouldBe Right(0L)

      fixture.sql.getValue should include("payload, 0 AS subject_id, tenant_id")
    }

    "read call rows with the spelling of the agent in the dependency table" in {
      val fixture = new Fixture(needsSubjectId = true)
      fixture.rowCount(1)
      doReturn("r-1").when(fixture.rows).getString(1)
      doReturn("AGENT-A").when(fixture.rows).getString(2)
      doReturn("quota").when(fixture.rows).getString(3)
      doReturn("reserve").when(fixture.rows).getString(4)
      doReturn("""{"units":5}""").when(fixture.rows).getString(5)
      doReturn(null).when(fixture.rows).getString(6)
      doReturn("quota busy").when(fixture.rows).getString(7)
      doReturn(at("27 23:59:59")).when(fixture.rows).getTimestamp(8)
      doReturn("20261127").when(fixture.rows).getString(9)
      doReturn(23).when(fixture.rows).getInt(10)
      val read = mutable.Buffer.empty[CallRow]

      fixture.repository.callRows(hour = hour, runIds = Vector("r-1"))(read += _) shouldBe Right(1L)

      read.toVector shouldBe Vector(
        CallRow(
          runId = "r-1",
          agentName = "AGENT-A",
          dependency = "quota",
          method = "reserve",
          request = """{"units":5}""",
          response = None,
          error = Some("quota busy"),
          createdAt = Instant.parse("2026-11-27T23:59:59Z"),
          partition = hour.previous
        )
      )
      fixture.sql.getValue shouldBe "SELECT run_id, agent_name, dependency, method, request, response, error, " +
        "created_at, datadate, hour FROM dependency_calls " +
        "WHERE ((datadate = ? AND hour = ?) OR (datadate = ? AND hour = ?) OR (datadate = ? AND hour = ?)) " +
        "AND agent_name = ? AND run_id IN (?)"
      verify(fixture.statement).setString(7, "AGENT-A")
    }

    "report a failed query as an I/O error and not reuse the connection" in {
      val fixture = new Fixture(needsSubjectId = true)
      doThrow(new SQLException("connection reset")).when(fixture.statement).executeQuery()

      fixture.repository.runIds(hour) shouldBe Left(ReplayError.Io("a warehouse query failed: connection reset"))

      verify(fixture.connector).giveBack(fixture.connection, false)
    }
  }
}

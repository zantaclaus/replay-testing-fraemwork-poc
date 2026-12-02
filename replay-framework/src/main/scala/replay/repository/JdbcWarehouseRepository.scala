package replay.repository

import com.google.inject.Inject
import com.google.inject.Singleton
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Timestamp
import java.util.Locale
import replay.adapter.ReplayAdapter
import replay.config.ReplaySettings
import replay.model.CallRow
import replay.model.HourId
import replay.model.NoPrint
import replay.model.ReplayError
import replay.model.RowKind
import replay.model.TaskRow
import scala.util.Failure
import scala.util.Success
import scala.util.Try
import scala.util.Using

// The warehouse over JDBC and the MySQL wire protocol. Nothing is sorted or grouped on the server:
// the source model says that is expensive there, so ownership and order are worked out locally.
@Singleton
class JdbcWarehouseRepository @Inject() (
    replaySettings: ReplaySettings,
    replayAdapter: ReplayAdapter,
    warehouseConnector: WarehouseConnector
) extends WarehouseRepository {

  private val warehouse = replaySettings.warehouse
  private val data = replayAdapter.dataConfig

  // A run that started in the hour before has its first INPUT row there, so that hour is read as well.
  override def runIds(hour: HourId): Either[ReplayError, Vector[String]] = {
    val partitions = Vector(hour.previous, hour)
    val stateIds = data.selectingStateIds.toVector.sorted
    val sql = s"SELECT run_id, created_at FROM ${warehouse.taskTable} WHERE ${in(partitions)} " +
      s"AND agent_name = ? AND kind = 'INPUT' AND state_id IN (${marks(stateIds.size)})"
    fold(
      sql = sql,
      values = values(partitions) ++ Vector(data.agentName) ++ stateIds,
      start = Map.empty[String, Timestamp]
    ) { (firstInput, row) =>
      val runId = row.getString(1)
      val at = row.getTimestamp(2)
      if (firstInput.get(runId).forall(_.after(at))) firstInput.updated(runId, at) else firstInput
    }.map { firstInput =>
      val from = Timestamp.valueOf(hour.start)
      val until = Timestamp.valueOf(hour.next.start)
      firstInput.toVector.filter { case (_, at) => at.before(until) && at.compareTo(from) >= 0 }
        .sortBy { case (runId, at) => (at.getTime, runId) }
        .map(_._1)
    }
  }

  override def taskRows(hour: HourId, runIds: Vector[String])(handle: TaskRow => Unit): Either[ReplayError, Long] = {
    val partitions = Vector(hour.previous, hour, hour.next)
    // S2: the personal identifier leaves the warehouse only when the adapter needs it.
    val subject = if (data.needsSubjectId) "subject_id" else "0 AS subject_id"
    val sql = s"SELECT run_id, work_item_id, agent_name, state_id, kind, payload, $subject, tenant_id, created_at, " +
      s"datadate, hour FROM ${warehouse.taskTable} WHERE ${in(partitions)} AND agent_name = ? " +
      s"AND run_id IN (${marks(runIds.size)})"
    // A row of a kind the tool does not know is never handed on as if it were an INPUT row. The query is read
    // to its end, and then it fails with the first such kind.
    fold(
      sql = sql,
      values = values(partitions) ++ Vector(data.agentName) ++ runIds,
      start = JdbcWarehouseRepository.TaskRead(rows = 0L, unknownKind = None)
    ) { (read, row) =>
      RowKind.parse(Option(row.getString(5)).getOrElse("")) match {
        case Left(problem) =>
          read.copy(
            rows = read.rows + 1,
            unknownKind = read.unknownKind.orElse(Some(s"$problem in run ${row.getString(1)}"))
          )
        case Right(kind) =>
          handle(
            TaskRow(
              runId = row.getString(1),
              workItemId = row.getLong(2),
              agentName = row.getString(3),
              stateId = row.getInt(4),
              kind = kind,
              payload = Option(row.getString(6)).getOrElse(JdbcWarehouseRepository.NullJson),
              subjectId = NoPrint(row.getLong(7)),
              tenantId = row.getInt(8),
              createdAt = row.getTimestamp(9).toInstant,
              partition = partition(datadate = row.getString(10), hourOfDay = row.getInt(11), fallback = hour)
            )
          )
          read.copy(rows = read.rows + 1)
      }
    }.flatMap { read =>
      read.unknownKind
        .map[ReplayError](problem => ReplayError.Io(s"the task table of hour ${hour.key} cannot be read: $problem"))
        .toLeft(read.rows)
    }
  }

  override def callRows(hour: HourId, runIds: Vector[String])(handle: CallRow => Unit): Either[ReplayError, Long] = {
    val partitions = Vector(hour.previous, hour, hour.next)
    val sql = "SELECT run_id, agent_name, dependency, method, request, response, error, created_at, datadate, hour " +
      s"FROM ${warehouse.callTable} WHERE ${in(partitions)} AND agent_name = ? AND run_id IN (${marks(runIds.size)})"
    fold(sql = sql, values = values(partitions) ++ Vector(data.dependencyAgentName) ++ runIds, start = 0L) {
      (rows, row) =>
        handle(
          CallRow(
            runId = row.getString(1),
            agentName = row.getString(2),
            dependency = row.getString(3),
            method = row.getString(4),
            request = Option(row.getString(5)).getOrElse(JdbcWarehouseRepository.NullJson),
            response = Option(row.getString(6)),
            error = Option(row.getString(7)),
            createdAt = row.getTimestamp(8).toInstant,
            partition = partition(datadate = row.getString(9), hourOfDay = row.getInt(10), fallback = hour)
          )
        )
        rows + 1
    }
  }

  private def in(partitions: Vector[HourId]): String =
    partitions.map(_ => "(datadate = ? AND hour = ?)").mkString("(", " OR ", ")")

  private def values(partitions: Vector[HourId]): Vector[Any] =
    partitions.flatMap(partition => Vector[Any](partition.datadate, partition.hour))

  private def marks(count: Int): String = Vector.fill(count)("?").mkString(", ")

  private def partition(datadate: String, hourOfDay: Int, fallback: HourId): HourId =
    HourId.parse("%s%02d".formatLocal(Locale.ROOT, datadate, hourOfDay)).getOrElse(fallback)

  // Runs one query on a borrowed connection and folds its rows, one at a time, into a result that starts at `start`.
  private def fold[A](sql: String, values: Vector[Any], start: A)(step: (A, ResultSet) => A): Either[ReplayError, A] =
    warehouseConnector.borrow().flatMap { connection =>
      val ran = Try {
        Using.resource(connection.prepareStatement(sql)) { statement =>
          if (warehouse.streamRows) statement.setFetchSize(Integer.MIN_VALUE)
          statement.setQueryTimeout(warehouse.queryTimeoutSeconds)
          bind(statement = statement, values = values)
          Using.resource(statement.executeQuery()) { rows =>
            Iterator.continually(rows.next()).takeWhile(identity).foldLeft(start)((result, _) => step(result, rows))
          }
        }
      }
      warehouseConnector.giveBack(connection = connection, usable = ran.isSuccess)
      ran match {
        case Success(result) => Right(result)
        case Failure(error) => Left(ReplayError.Io(s"a warehouse query failed: ${error.getMessage}"))
      }
    }

  private def bind(statement: PreparedStatement, values: Vector[Any]): Unit =
    values.zipWithIndex.foreach {
      case (value: Int, index) => statement.setInt(index + 1, value)
      case (value: Long, index) => statement.setLong(index + 1, value)
      case (value, index) => statement.setString(index + 1, value.toString)
    }
}

object JdbcWarehouseRepository {
  // A NULL payload is kept as JSON null, so the run is later reported as missing data instead of breaking the pack.
  private val NullJson = "null"

  // What reading the task table found so far: the rows, and the first row kind that the tool does not know.
  private final case class TaskRead(rows: Long, unknownKind: Option[String])
}

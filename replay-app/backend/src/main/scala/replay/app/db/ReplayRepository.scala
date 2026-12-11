package replay.app.db

import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Types
import java.time.Instant
import replay.app.model.ImageRef
import replay.app.model.Replay
import replay.app.model.ReplayState
import replay.app.model.ReplayWindow
import replay.app.model.VerdictCounts
import scala.util.Using

// The replays that will run before one that waits: those that run now, and those that wait and were asked earlier.
final case class Ahead(
    running: Int,
    waiting: Int
)

// The table of replays. Every method is one statement.
final class ReplayRepository(database: Database) {

  private val Columns =
    "id, image_repository, image_tag, image_digest, handler, from_hour, to_hour, state, failure, started_by, " +
      "created_at_ms, started_at_ms, finished_at_ms, hours_present, " +
      "runs, runs_match, runs_expected, runs_mismatch, runs_couldnt"

  def insert(replay: Replay): Unit =
    update(
      s"insert into replays ($Columns) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
      replay.id,
      replay.image.repository,
      replay.image.tag,
      replay.image.digest,
      replay.handler,
      replay.window.fromKey,
      replay.window.toKey,
      replay.state.name,
      replay.failure,
      replay.startedBy,
      replay.createdAt.toEpochMilli,
      replay.startedAt.map(_.toEpochMilli),
      replay.finishedAt.map(_.toEpochMilli),
      replay.hoursPresent,
      replay.totals.map(_.runs),
      replay.totals.map(_.matched),
      replay.totals.map(_.expected),
      replay.totals.map(_.mismatch),
      replay.totals.map(_.couldnt)
    )

  def find(id: String): Option[Replay] =
    query(s"select $Columns from replays where id = ?", id).headOption

  // The newest replays first.
  def newest(limit: Int): Vector[Replay] =
    query(s"select $Columns from replays order by created_at_ms desc, id desc limit ?", limit)

  // The replays that wait, the oldest first: the order in which they will run.
  def queued(): Vector[Replay] =
    query(
      s"select $Columns from replays where state = ? order by created_at_ms, id",
      ReplayState.Queued.name
    )

  // How many replays will run before this one. Both counts come from one statement, so they fit each other.
  def ahead(replay: Replay): Ahead =
    database.withConnection { connection =>
      Using.resource(
        connection.prepareStatement(
          "select state, count(*) from replays where state in (?, ?) or (state = ? and (created_at_ms < ? or " +
            "(created_at_ms = ? and id < ?))) group by state"
        )
      ) { statement =>
        bind(
          statement,
          Seq(
            ReplayState.Pulling.name,
            ReplayState.Replaying.name,
            ReplayState.Queued.name,
            replay.createdAt.toEpochMilli,
            replay.createdAt.toEpochMilli,
            replay.id
          )
        )
        Using.resource(statement.executeQuery()) { rows =>
          val counts =
            Iterator.continually(rows).takeWhile(_.next()).map(row => row.getString(1) -> row.getInt(2)).toMap
          Ahead(
            running = counts.getOrElse(ReplayState.Pulling.name, 0) + counts.getOrElse(ReplayState.Replaying.name, 0),
            waiting = counts.getOrElse(ReplayState.Queued.name, 0)
          )
        }
      }
    }

  // `hoursPresent`: how many hours of the time range are in the App already, before this pull.
  def markPulling(id: String, at: Instant, hoursPresent: Int): Unit =
    update(
      "update replays set state = ?, started_at_ms = ?, hours_present = ? where id = ?",
      ReplayState.Pulling.name,
      at.toEpochMilli,
      hoursPresent,
      id
    )

  def markReplaying(id: String): Unit =
    update("update replays set state = ? where id = ?", ReplayState.Replaying.name, id)

  def markDone(id: String, totals: VerdictCounts, at: Instant): Unit =
    update(
      "update replays set state = ?, finished_at_ms = ?, runs = ?, runs_match = ?, runs_expected = ?, " +
        "runs_mismatch = ?, runs_couldnt = ? where id = ?",
      ReplayState.Done.name,
      at.toEpochMilli,
      totals.runs,
      totals.matched,
      totals.expected,
      totals.mismatch,
      totals.couldnt,
      id
    )

  def markFailed(id: String, failure: String, at: Instant): Unit =
    update(
      "update replays set state = ?, failure = ?, finished_at_ms = ? where id = ?",
      ReplayState.Failed.name,
      failure.take(ReplayRepository.MaxFailureLength),
      at.toEpochMilli,
      id
    )

  // After a restart no replay runs any more: the ones that were running get this failure. Returns how many.
  def failRunning(failure: String, at: Instant): Int =
    update(
      "update replays set state = ?, failure = ?, finished_at_ms = ? where state in (?, ?)",
      ReplayState.Failed.name,
      failure.take(ReplayRepository.MaxFailureLength),
      at.toEpochMilli,
      ReplayState.Pulling.name,
      ReplayState.Replaying.name
    )

  private def update(sql: String, values: Any*): Int =
    database.withConnection { connection =>
      Using.resource(connection.prepareStatement(sql)) { statement =>
        bind(statement, values)
        statement.executeUpdate()
      }
    }

  private def query(sql: String, values: Any*): Vector[Replay] =
    database.withConnection { connection =>
      Using.resource(connection.prepareStatement(sql)) { statement =>
        bind(statement, values)
        Using.resource(statement.executeQuery()) { rows =>
          Iterator.continually(rows).takeWhile(_.next()).map(read).toVector
        }
      }
    }

  // An empty Option is NULL. Every other value is a text or a number.
  private def bind(statement: PreparedStatement, values: Seq[Any]): Unit =
    values.zipWithIndex.foreach { case (value, index) =>
      val position = index + 1
      value match {
        case None => statement.setNull(position, Types.NULL)
        case Some(inner) => statement.setObject(position, inner)
        case plain => statement.setObject(position, plain)
      }
    }

  private def read(rows: ResultSet): Replay =
    Replay(
      id = rows.getString("id"),
      image = ImageRef(
        repository = rows.getString("image_repository"),
        tag = rows.getString("image_tag"),
        digest = rows.getString("image_digest")
      ),
      handler = rows.getString("handler"),
      window = ReplayWindow
        .ofKeys(fromKey = rows.getString("from_hour"), toKey = rows.getString("to_hour"))
        .fold(problem => throw new IllegalStateException(problem), identity),
      state =
        ReplayState.parse(rows.getString("state")).fold(problem => throw new IllegalStateException(problem), identity),
      failure = Option(rows.getString("failure")),
      startedBy = Option(rows.getString("started_by")),
      createdAt = Instant.ofEpochMilli(rows.getLong("created_at_ms")),
      startedAt = optionalLong(rows, "started_at_ms").map(Instant.ofEpochMilli),
      finishedAt = optionalLong(rows, "finished_at_ms").map(Instant.ofEpochMilli),
      hoursPresent = optionalLong(rows, "hours_present").map(_.toInt),
      totals = optionalLong(rows, "runs").map { runs =>
        VerdictCounts(
          runs = runs,
          matched = rows.getLong("runs_match"),
          expected = rows.getLong("runs_expected"),
          mismatch = rows.getLong("runs_mismatch"),
          couldnt = rows.getLong("runs_couldnt")
        )
      }
    )

  private def optionalLong(rows: ResultSet, column: String): Option[Long] = {
    val value = rows.getLong(column)
    if (rows.wasNull()) None else Some(value)
  }
}

object ReplayRepository {
  // The width of the column `failure`.
  val MaxFailureLength = 1000
}

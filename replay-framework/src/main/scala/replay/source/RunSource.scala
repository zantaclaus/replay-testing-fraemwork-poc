package replay.source

import cats.data.EitherT
import replay.model.CallRow
import replay.model.HourId
import replay.model.ReplayError
import replay.model.TaskRow
import scala.concurrent.Future

final case class FetchSummary(
    runs: Long,
    queries: Long
)

// Receives rows one at a time, in any order, so a source never has to hold a batch in memory.
trait RowSink {
  def taskRow(row: TaskRow): Unit
  def callRow(row: CallRow): Unit

  // All rows of these runs were delivered, including rows in the hour before and the hour after.
  def batchDone(runIds: Vector[String]): Either[ReplayError, Unit]
}

// The one interface to recorded data. The real warehouse and the stand-in both implement it.
trait RunSource {

  // Runs whose first INPUT row at a selecting state id falls in this hour.
  def countRuns(hour: HourId): EitherT[Future, ReplayError, Long]

  def fetchRuns(hour: HourId, batchSize: Int, sink: RowSink): EitherT[Future, ReplayError, FetchSummary]

  def fetchRunsById(hour: HourId, runIds: Vector[String], sink: RowSink): EitherT[Future, ReplayError, FetchSummary]
}

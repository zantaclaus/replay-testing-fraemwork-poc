package replay.repository

import replay.model.CallRow
import replay.model.HourId
import replay.model.ReplayError
import replay.model.TaskRow

// The three queries the framework needs from the warehouse. Every query filters on datadate and hour.
trait WarehouseRepository {

  // The runs that belong to this hour: their first INPUT row at a selecting state id falls in it.
  def runIds(hour: HourId): Either[ReplayError, Vector[String]]

  // The rows of these runs, in any order, from the hour before, the hour and the hour after. Returns the row count.
  def taskRows(hour: HourId, runIds: Vector[String])(handle: TaskRow => Unit): Either[ReplayError, Long]

  def callRows(hour: HourId, runIds: Vector[String])(handle: CallRow => Unit): Either[ReplayError, Long]
}

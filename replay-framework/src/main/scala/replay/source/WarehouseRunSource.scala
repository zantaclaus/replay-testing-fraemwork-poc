package replay.source

import cats.data.EitherT
import com.google.inject.Inject
import com.google.inject.Singleton
import replay.model.HourId
import replay.model.ReplayError
import replay.repository.WarehouseRepository
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

// The real warehouse as a RunSource: list the run ids of the hour, then fetch their rows batch by batch.
// The batch size is a setting, because most of a query's cost is fixed (docs/0-requirements.md, section 3.3).
@Singleton
class WarehouseRunSource @Inject() (warehouseRepository: WarehouseRepository)(implicit
    executionContext: ExecutionContext
) extends RunSource {

  override def countRuns(hour: HourId): EitherT[Future, ReplayError, Long] =
    EitherT(Future(warehouseRepository.runIds(hour).map(_.size.toLong)))

  override def fetchRuns(hour: HourId, batchSize: Int, sink: RowSink): EitherT[Future, ReplayError, FetchSummary] =
    EitherT(Future {
      warehouseRepository.runIds(hour).flatMap { runIds =>
        fetch(hour = hour, runIds = runIds, batchSize = batchSize, sink = sink)
          .map(summary => summary.copy(queries = summary.queries + 1))
      }
    })

  override def fetchRunsById(
      hour: HourId,
      runIds: Vector[String],
      sink: RowSink
  ): EitherT[Future, ReplayError, FetchSummary] =
    EitherT(Future(fetch(hour = hour, runIds = runIds, batchSize = math.max(1, runIds.size), sink = sink)))

  private def fetch(
      hour: HourId,
      runIds: Vector[String],
      batchSize: Int,
      sink: RowSink
  ): Either[ReplayError, FetchSummary] =
    runIds.grouped(batchSize).foldLeft[Either[ReplayError, FetchSummary]](Right(FetchSummary(runs = 0, queries = 0))) {
      (fetched, batch) =>
        for {
          summary <- fetched
          _ <- warehouseRepository.taskRows(hour = hour, runIds = batch)(sink.taskRow)
          _ <- warehouseRepository.callRows(hour = hour, runIds = batch)(sink.callRow)
          _ <- sink.batchDone(batch)
        } yield FetchSummary(runs = summary.runs + batch.size, queries = summary.queries + 2)
    }
}

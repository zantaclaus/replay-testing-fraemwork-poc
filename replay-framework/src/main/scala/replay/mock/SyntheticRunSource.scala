package replay.mock

import cats.data.EitherT
import com.google.inject.Inject
import com.google.inject.Singleton
import java.util.Locale
import java.util.SplittableRandom
import replay.adapter.ReplayAdapter
import replay.config.ReplaySettings
import replay.model.HourId
import replay.model.ReplayError
import replay.source.FetchSummary
import replay.source.RowSink
import replay.source.RunSource
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.util.Try

// The stand-in warehouse. It makes up recorded runs on demand from a seed, so it needs no disk and is repeatable,
// and it takes as long as the source model says the real warehouse would. The rows of a query also arrive as they
// would: nothing at first, then run after run.
@Singleton
class SyntheticRunSource @Inject() (
    replaySettings: ReplaySettings,
    replayAdapter: ReplayAdapter,
    sourceModel: SourceModel,
    querySlots: QuerySlots
)(implicit executionContext: ExecutionContext)
    extends RunSource {

  private val RunIdPattern = "r-(\\d{10})-(\\d+)".r

  override def countRuns(hour: HourId): EitherT[Future, ReplayError, Long] =
    EitherT(Future(
      query(modelledMs = sourceModel.countMs)(_ =>
        Right(SyntheticRunSource.runsIn(
          hour = hour,
          replaySettings = replaySettings
        ).toLong)
      )
    ))

  override def fetchRuns(hour: HourId, batchSize: Int, sink: RowSink): EitherT[Future, ReplayError, FetchSummary] = {
    val runIds = (0 until SyntheticRunSource.runsIn(hour = hour, replaySettings = replaySettings)).toVector
      .map(index => SyntheticRunSource.runId(hour = hour, index = index))
    fetch(hour = hour, runIds = runIds, batchSize = batchSize, sink = sink)
  }

  override def fetchRunsById(
      hour: HourId,
      runIds: Vector[String],
      sink: RowSink
  ): EitherT[Future, ReplayError, FetchSummary] =
    fetch(hour = hour, runIds = runIds, batchSize = math.max(1, runIds.size), sink = sink)

  private def fetch(
      hour: HourId,
      runIds: Vector[String],
      batchSize: Int,
      sink: RowSink
  ): EitherT[Future, ReplayError, FetchSummary] =
    EitherT(Future {
      SyntheticAgent.find(replayAdapter.name).flatMap { agent =>
        runIds.grouped(batchSize).foldLeft[Either[ReplayError, FetchSummary]](Right(FetchSummary(
          runs = 0,
          queries = 0
        ))) {
          (fetched, batch) =>
            for {
              summary <- fetched
              _ <- query(modelledMs = streams => sourceModel.fetchMs(runs = batch.size, activeStreams = streams)) {
                started =>
                  val streams = querySlots.active
                  Right(batch.zipWithIndex.foreach { case (runId, position) =>
                    pause(sourceModel.stallMs(hour = hour, index = summary.runs + position))
                    val arrival = sourceModel.arrivalMs(position = position, activeStreams = streams)
                    pause(started + sourceModel.sleepMs(arrival) - System.currentTimeMillis())
                    deliver(agent = agent, hour = hour, runId = runId, sink = sink)
                  })
              }
              _ <- sink.batchDone(batch)
            } yield FetchSummary(runs = summary.runs + batch.size, queries = summary.queries + 1)
        }
      }
    })

  // Rows arrive unordered from the real warehouse, so the stand-in delivers calls first and task rows reversed.
  // A run id that this hour does not hold gets no rows, as in a real warehouse.
  private def deliver(agent: SyntheticAgent, hour: HourId, runId: String, sink: RowSink): Unit = {
    val known = SyntheticRunSource.runsIn(hour = hour, replaySettings = replaySettings)
    runId match {
      case RunIdPattern(key, digits) if key == hour.key =>
        digits.toIntOption.filter(_ < known).foreach { index =>
          val random = SyntheticRunSource.randomFor(hour = hour, index = index, replaySettings = replaySettings)
          val run = agent.run(runId = runId, hour = hour, random = random, payloadKb = replaySettings.mock.payloadKb)
          run.callRows.reverse.foreach(sink.callRow)
          run.taskRows.reverse.foreach(sink.taskRow)
        }
      case _ => ()
    }
  }

  private def pause(millis: Long): Unit = if (millis > 0) Thread.sleep(millis)

  // Holds a query slot for as long as the modelled query takes. The time already spent making up rows counts.
  // The body gets the time at which the query began, to send its rows at the right moments.
  private def query[A](modelledMs: Int => Double)(body: Long => Either[ReplayError, A]): Either[ReplayError, A] =
    querySlots.acquire().flatMap { slot =>
      // The slot is given back whatever happens, also when the sleeping query is interrupted.
      try {
        val started = System.currentTimeMillis()
        val result = Try(body(started)).toEither.left
          .map[ReplayError](error => ReplayError.Io(s"stand-in warehouse failed: $error"))
          .flatten
        val remaining = sourceModel.sleepMs(modelledMs(querySlots.active)) - (System.currentTimeMillis() - started)
        if (remaining > 0) Thread.sleep(remaining)
        result
      } finally querySlots.release(slot)
    }
}

object SyntheticRunSource {
  // More runs than an hour can hold: an index never reaches into the digits of the hour.
  private val IndexRoom = 1000000000L

  def runId(hour: HourId, index: Int): String = "r-%s-%06d".formatLocal(Locale.ROOT, hour.key, index)

  // The same seed, hour and index always give the same recorded run, and no two runs share a stream:
  // the hour and the index each have their own digits in the number that the seed is mixed with.
  def randomFor(hour: HourId, index: Int, replaySettings: ReplaySettings): SplittableRandom =
    new SplittableRandom((replaySettings.mock.seed * 1000003L) ^ (hour.key.toLong * IndexRoom + index.toLong))

  // Traffic follows the day: the busiest hour is late evening, as in production.
  def runsIn(hour: HourId, replaySettings: ReplaySettings): Int = {
    val dayCurve = 1.0 + 0.6 * math.cos(2 * math.Pi * (hour.hour - 22) / 24.0)
    val jitter = 0.95 + 0.1 * new SplittableRandom(replaySettings.mock.seed + hour.key.toLong).nextDouble()
    math.max(1, math.round(replaySettings.mock.runsPerHour * dayCurve * jitter).toInt)
  }
}

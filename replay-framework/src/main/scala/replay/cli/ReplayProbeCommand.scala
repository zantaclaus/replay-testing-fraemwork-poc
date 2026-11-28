package replay.cli

import cats.data.EitherT
import com.google.inject.Inject
import replay.config.ReplayOptions
import replay.logging.Logging
import replay.model.CallRow
import replay.model.HourId
import replay.model.ReplayError
import replay.model.TaskRow
import replay.precheck.Prechecks
import replay.source.RowSink
import replay.source.RunSource
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

final case class ProbeMeasure(
    batchSize: Int,
    runs: Int,
    seconds: Double,
    megabytes: Double
)

// Measures how the time of one fetch batch depends on its size, on the source that is configured.
// The source model says most of a query's cost is fixed. This tells whether that holds for the real warehouse,
// and so which batch size to use. It discards every row it reads.
class ReplayProbeCommand @Inject() (
    replayOptions: ReplayOptions,
    prechecks: Prechecks,
    runSource: RunSource
)(implicit executionContext: ExecutionContext)
    extends Command
    with Logging {

  private val DefaultSizes = "250,500,1000,2000,5000"
  private val TimedBatch = 2
  private val ReferenceSize = 2000

  override def run(): EitherT[Future, ReplayError, Unit] =
    for {
      _ <- EitherT.fromEither[Future](prechecks.storeEnvironment())
      hour <- EitherT.fromEither[Future](
        replayOptions.require("hour").flatMap(key => HourId.parse(key).left.map(ReplayError.Setup(_)))
      )
      sizes <- EitherT.fromEither[Future](batchSizes())
      _ = log.info(s"probe       hour ${hour.key} · one stream · batch $TimedBatch of every size is timed")
      measures <- sizes.foldLeft(EitherT.rightT[Future, ReplayError](Vector.empty[ProbeMeasure])) { (measured, size) =>
        measured.flatMap(done => measure(hour = hour, batchSize = size).map(done :+ _))
      }
    } yield explain(measures)

  private def batchSizes(): Either[ReplayError, Vector[Int]] = {
    val sizes = replayOptions.get("batchSizes").getOrElse(DefaultSizes).split(",").toVector.map(_.trim.toIntOption)
    if (sizes.nonEmpty && sizes.forall(_.exists(_ > 0))) Right(sizes.flatten)
    else Left(ReplayError.Setup("batchSizes must be a list of positive numbers, for example 250,500,1000"))
  }

  private def measure(hour: HourId, batchSize: Int): EitherT[Future, ReplayError, ProbeMeasure] = {
    val sink = new ReplayProbeCommand.ProbeSink(maxBatches = TimedBatch)
    EitherT(runSource.fetchRuns(hour = hour, batchSize = batchSize, sink = sink).value.map {
      case Left(ReplayError.Stopped(_)) | Right(_) =>
        val measured = sink.lastBatch(batchSize)
        log.info(
          f"size ${measured.batchSize}%,6d   ${measured.seconds}%6.1f s for ${measured.runs}%,d runs   " +
            f"${measured.runs / measured.seconds}%5.0f runs/s   ${measured.megabytes / measured.seconds}%5.1f MB/s"
        )
        Right(measured)
      case Left(error) => Left(error)
    })
  }

  // Fits seconds = fixed + perRun * runs through the measures, and says what that means for the batch size.
  private def explain(measures: Vector[ProbeMeasure]): Unit =
    if (measures.map(_.runs).distinct.size > 1) {
      val meanRuns = measures.map(_.runs.toDouble).sum / measures.size
      val meanSeconds = measures.map(_.seconds).sum / measures.size
      val spread = measures.map(measure => math.pow(measure.runs - meanRuns, 2)).sum
      val perRun =
        math.max(0.0, measures.map(measure => (measure.runs - meanRuns) * (measure.seconds - meanSeconds)).sum / spread)
      val fixed = math.max(0.0, meanSeconds - perRun * meanRuns)
      val atReference = ReferenceSize / (fixed + perRun * ReferenceSize)
      log.info(f"model       one query costs about $fixed%.1f s, plus ${perRun * 1000}%.1f ms for every run")
      if (perRun > 0) {
        val ceiling = 1 / perRun
        log.info(
          f"            a stream with batches of $ReferenceSize%,d reaches $atReference%.0f runs/s, " +
            f"${atReference / ceiling * 100}%.0f%% of the $ceiling%.0f runs/s that no batch size can exceed"
        )
      }
      log.info(
        if (perRun > 0)
          f"advice      a batch of ${fixed / perRun}%,.0f runs reaches half of that ceiling, four times as many reach 80%%. " +
            "Beyond that the heap limits the batch size, not the speed"
        else
          "advice      the time of a query does not grow with its size here: use the largest batch that fits in the heap"
      )
    } else log.info("model       not enough different batch sizes to fit a model")
}

object ReplayProbeCommand {

  // Counts and times batches, keeps nothing, and stops the fetch when it has seen enough.
  private final class ProbeSink(maxBatches: Int) extends RowSink {
    private val started = System.nanoTime()
    private var ends = Vector.empty[Long]
    private var sizes = Vector.empty[Int]
    private var batchBytes = 0L
    private var lastBytes = 0L

    override def taskRow(row: TaskRow): Unit = batchBytes += row.payload.length

    override def callRow(row: CallRow): Unit = batchBytes += row.request.length + row.response.fold(0)(_.length)

    override def batchDone(runIds: Vector[String]): Either[ReplayError, Unit] = {
      ends = ends :+ System.nanoTime()
      sizes = sizes :+ runIds.size
      lastBytes = batchBytes
      batchBytes = 0L
      if (ends.size >= maxBatches) Left(ReplayError.Stopped("the probe has seen enough")) else Right(())
    }

    def lastBatch(batchSize: Int): ProbeMeasure = {
      val from = ends.dropRight(1).lastOption.getOrElse(started)
      ProbeMeasure(
        batchSize = batchSize,
        runs = sizes.lastOption.getOrElse(0),
        seconds = math.max(0.001, (ends.lastOption.getOrElse(started) - from) / 1e9),
        megabytes = lastBytes / (1024.0 * 1024)
      )
    }
  }
}

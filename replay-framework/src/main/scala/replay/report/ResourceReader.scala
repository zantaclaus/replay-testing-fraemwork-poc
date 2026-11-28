package replay.report

import com.google.inject.Inject
import com.google.inject.Singleton
import java.nio.file.Files
import java.nio.file.Path
import replay.config.ReplaySettings
import replay.store.DataLayout
import scala.jdk.CollectionConverters._
import scala.util.Try
import scala.util.Using

// Turns the resource samples of a session into the series the report shows (R13).
@Singleton
class ResourceReader @Inject() (replaySettings: ReplaySettings, dataLayout: DataLayout) {

  private val MaxPoints = 600
  // A pause of more than three sampling intervals is a gap. The chart breaks its line there.
  private val GapIntervals = 3

  def read(session: String): ReportResources = {
    val scheduler = rows(dataLayout.sessionDirectory(session).resolve(DataLayout.ResourcesFile))
    val workers = workerHeap(session)
    val start = (scheduler.map(_.head) ++ workers.map(_._1)).minOption.getOrElse(0.0)
    val schedulerGap = GapIntervals * replaySettings.resourceIntervalMs / 1000.0
    val workerGap = GapIntervals * replaySettings.workerHeapIntervalMs / 1000.0

    def column(index: Int): Vector[(Double, Double)] =
      scheduler.flatMap(row => row.lift(index).filterNot(_.isNaN).map(value => row.head -> value))

    ReportResources(
      Vector(
        series(
          key = "processMb",
          title = "Process memory of all JVMs",
          samples = column(2),
          start = start,
          gap = schedulerGap
        ),
        series(
          key = "schedulerHeapMb",
          title = "Heap of the scheduler",
          samples = column(1),
          start = start,
          gap = schedulerGap
        ),
        series(
          key = "workerHeapMb",
          title = "Largest heap of a worker",
          samples = workers,
          start = start,
          gap = workerGap
        ),
        series(
          key = "diskMb",
          title = "Disk under the data root",
          samples = column(4),
          start = start,
          gap = schedulerGap
        )
      )
    )
  }

  // Every worker samples its own heap. At each moment the chart shows the largest one.
  private def workerHeap(session: String): Vector[(Double, Double)] = {
    val units = dataLayout.sessionDirectory(session).resolve("units")
    val files = Using(Files.walk(units)) { walk =>
      walk.iterator().asScala.filter(_.getFileName.toString.endsWith("-heap.csv")).toVector
    }.getOrElse(Vector.empty)
    val slotMs = replaySettings.workerHeapIntervalMs.toDouble
    files.flatMap(rows).filter(_.size > 1).groupBy(row => math.floor(row.head / slotMs)).toVector.sortBy(_._1).map {
      case (slot, sameSlot) => (slot * slotMs, sameSlot.map(_(1)).max)
    }
  }

  // At most MaxPoints points per series. Each point is the largest value of its bucket, so no peak is lost.
  private def series(
      key: String,
      title: String,
      samples: Vector[(Double, Double)],
      start: Double,
      gap: Double
  ): ResourceSeries = {
    val bucket = math.max(1, math.ceil(samples.size.toDouble / MaxPoints).toInt)
    val points = samples.grouped(bucket).toVector.map { sameBucket =>
      ResourcePoint(t = (sameBucket.last._1 - start) / 1000.0, v = sameBucket.map(_._2).max)
    }
    ResourceSeries(
      key = key,
      title = title,
      unit = "MB",
      peak = points.map(_.v).maxOption.getOrElse(0.0),
      gapSeconds = gap * bucket,
      points = points
    )
  }

  // Each line is a list of numbers. An empty field is a value that could not be measured.
  private def rows(file: Path): Vector[Vector[Double]] =
    Try(Files.readAllLines(file).asScala.toVector).getOrElse(Vector.empty)
      .map(_.split(",", -1).toVector.map(field => field.toDoubleOption.getOrElse(Double.NaN)))
      .filter(row => row.headOption.exists(java.lang.Double.isFinite(_)))
}

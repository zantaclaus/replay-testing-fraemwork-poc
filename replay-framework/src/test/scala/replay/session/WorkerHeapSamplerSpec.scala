package replay.session

import java.nio.file.Files
import java.nio.file.Path
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.Millis
import org.scalatest.time.Seconds
import org.scalatest.time.Span
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import scala.jdk.CollectionConverters._

class WorkerHeapSamplerSpec extends AnyWordSpec with Matchers with Eventually {

  private val AnHour = 3600000L
  private val Sample = """\d+,\d+"""

  implicit override val patienceConfig: PatienceConfig =
    PatienceConfig(
      timeout = Span(length = 20, units = Seconds),
      interval = Span(length = 10, units = Millis)
    )

  private def sampler(intervalMs: Long): WorkerHeapSampler =
    new WorkerHeapSampler(TestSettings.load(Map("resources.workerHeapIntervalMs" -> intervalMs.toString)))

  // The heap file of a worker, in a folder of the hour that is not there yet.
  private def heapFile(): Path =
    Files.createTempDirectory("replay-worker-heap-spec").resolve("units").resolve("2026112810").resolve(
      "replay-heap.csv"
    )

  private def lines(file: Path): Vector[String] =
    if (Files.isRegularFile(file)) Files.readAllLines(file).asScala.toVector else Vector.empty

  "WorkerHeapSampler" should {
    "write the time and the heap of its JVM as soon as it starts, into a folder it makes itself" in {
      val file = heapFile()

      sampler(intervalMs = AnHour).start(file)

      eventually(lines(file).size shouldBe 1)
      all(lines(file)) should fullyMatch regex Sample
    }

    "write one more line at every interval" in {
      val file = heapFile()

      // A sampler cannot be stopped: it lives as long as its worker JVM. This one ticks until the specs end.
      sampler(intervalMs = 200).start(file)

      val written = eventually {
        val soFar = lines(file)
        soFar.size should be >= 2
        soFar
      }
      all(written) should fullyMatch regex Sample
    }

    "name the file after the step of its worker" in {
      Vector("sync", "replay").map(WorkerHeapSampler.fileName) shouldBe Vector("sync-heap.csv", "replay-heap.csv")
    }
  }
}

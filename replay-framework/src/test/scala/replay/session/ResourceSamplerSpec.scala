package replay.session

import java.nio.file.Files
import java.nio.file.Path
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.Millis
import org.scalatest.time.Seconds
import org.scalatest.time.Span
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.store.DataLayout
import scala.jdk.CollectionConverters._

class ResourceSamplerSpec extends AnyWordSpec with Matchers with Eventually {

  private val Session = "20261128-101500-00ff"
  private val BytesPerMb = 1024 * 1024
  private val AnHour = 3600000L

  // Time, heap and process memory change from sample to sample, and process memory is empty where `ps` may not
  // run. Two JVMs and 1 MB on disk are what the spec set up.
  private val Sample = """\d+,\d+,\d*,2,1"""

  implicit override val patienceConfig: PatienceConfig =
    PatienceConfig(
      timeout = Span(length = 20, units = Seconds),
      interval = Span(length = 10, units = Millis)
    )

  // A sampler of a scheduler with one running worker and 1 MB under its data root.
  private final class Fixture(intervalMs: Long) {
    private val settings = TestSettings.load(
      Map(
        "dataRoot" -> Files.createTempDirectory("replay-resource-sampler-spec").toString,
        "resources.intervalMs" -> intervalMs.toString
      )
    )
    private val layout = new DataLayout(replaySettings = settings, replayAdapter = mock(classOf[ReplayAdapter]))
    private val workerLauncher = mock(classOf[WorkerLauncher])
    // `ps` must find the worker, so the worker is this JVM.
    doReturn(Vector(ProcessHandle.current().pid())).when(workerLauncher).runningPids
    Files.write(settings.dataRoot.resolve("pack.bin"), new Array[Byte](BytesPerMb))

    val file: Path = layout.sessionDirectory(Session).resolve("resources.csv")
    val sampler = new ResourceSampler(replaySettings = settings, dataLayout = layout, workerLauncher = workerLauncher)

    def lines: Vector[String] = Files.readAllLines(file).asScala.toVector
  }

  "ResourceSampler" should {
    "write a header and a first sample when it starts, and a last sample when it stops" in {
      val fixture = new Fixture(intervalMs = AnHour)

      fixture.sampler.start(Session)
      eventually(fixture.lines.size shouldBe 2)
      fixture.sampler.stop(Session)

      val written = fixture.lines
      written.head shouldBe "epochMs,schedulerHeapMb,processMb,jvms,diskMb"
      written.tail.size shouldBe 2
      all(written.tail) should fullyMatch regex Sample
    }

    "go on in the same file when a session is resumed, and keep the samples it has" in {
      val fixture = new Fixture(intervalMs = AnHour)

      fixture.sampler.start(Session)
      eventually(fixture.lines.size shouldBe 2)
      fixture.sampler.stop(Session)
      fixture.sampler.start(Session)
      // The header, two samples of the first start and stop, and the first sample of the second start.
      eventually(fixture.lines.size shouldBe 4)
      fixture.sampler.stop(Session)

      val written = fixture.lines
      written.head shouldBe "epochMs,schedulerHeapMb,processMb,jvms,diskMb"
      written.tail.size shouldBe 4
      all(written.tail) should fullyMatch regex Sample
    }

    "write one more sample at every interval until it stops" in {
      val fixture = new Fixture(intervalMs = 20)

      fixture.sampler.start(Session)
      val written = eventually {
        val soFar = fixture.lines
        soFar.size should be >= 4
        soFar
      }
      fixture.sampler.stop(Session)

      all(written.tail) should fullyMatch regex Sample
    }
  }
}

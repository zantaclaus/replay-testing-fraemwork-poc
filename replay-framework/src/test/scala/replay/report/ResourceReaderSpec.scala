package replay.report

import java.nio.file.Files
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.store.DataLayout

class ResourceReaderSpec extends AnyWordSpec with Matchers {

  private val settings =
    TestSettings.load(Map("dataRoot" -> Files.createTempDirectory("replay-resources-spec").toString))
  private val adapter = mock(classOf[ReplayAdapter])
  doReturn("agent-a").when(adapter).name
  private val layout = new DataLayout(settings, adapter)
  private val reader = new ResourceReader(settings, layout)

  "ResourceReader" should {
    "turn the samples of the scheduler and of every worker into series on one time axis" in {
      val session = layout.sessionDirectory("s-1")
      Files.createDirectories(session.resolve("units").resolve("2026112810"))
      Files.createDirectories(session.resolve("units").resolve("2026112811"))
      // The third sample could not measure process memory, and the fourth could not measure the disk.
      Files.writeString(
        session.resolve("resources.csv"),
        "epochMs,schedulerHeapMb,processMb,jvms,diskMb\n1000,20,300,1,10\n6000,25,900,3,40\n11000,22,,3,80\n16000,21,700,2,\n"
      )
      Files.writeString(
        session.resolve("units").resolve("2026112810").resolve("replay-heap.csv"),
        "2000,100\n4000,340\n"
      )
      Files.writeString(session.resolve("units").resolve("2026112811").resolve("sync-heap.csv"), "4100,120\n6000,90\n")

      reader.read("s-1") shouldBe ReportResources(
        Vector(
          ResourceSeries(
            key = "processMb",
            title = "Process memory of all JVMs",
            unit = "MB",
            peak = 900.0,
            gapSeconds = 15.0,
            points = Vector(
              ResourcePoint(t = 0.0, v = 300.0),
              ResourcePoint(t = 5.0, v = 900.0),
              ResourcePoint(t = 15.0, v = 700.0)
            )
          ),
          ResourceSeries(
            key = "schedulerHeapMb",
            title = "Heap of the scheduler",
            unit = "MB",
            peak = 25.0,
            gapSeconds = 15.0,
            points = Vector(
              ResourcePoint(t = 0.0, v = 20.0),
              ResourcePoint(t = 5.0, v = 25.0),
              ResourcePoint(t = 10.0, v = 22.0),
              ResourcePoint(t = 15.0, v = 21.0)
            )
          ),
          ResourceSeries(
            key = "workerHeapMb",
            title = "Largest heap of a worker",
            unit = "MB",
            peak = 340.0,
            gapSeconds = 6.0,
            points = Vector(
              ResourcePoint(t = 1.0, v = 100.0),
              ResourcePoint(t = 3.0, v = 340.0),
              ResourcePoint(t = 5.0, v = 90.0)
            )
          ),
          ResourceSeries(
            key = "diskMb",
            title = "Disk under the data root",
            unit = "MB",
            peak = 80.0,
            gapSeconds = 15.0,
            points = Vector(
              ResourcePoint(t = 0.0, v = 10.0),
              ResourcePoint(t = 5.0, v = 40.0),
              ResourcePoint(t = 10.0, v = 80.0)
            )
          )
        )
      )
    }

    "give empty series for a session without samples" in {
      reader.read("s-none").series.map(series => (series.key, series.peak, series.points)) shouldBe Vector(
        ("processMb", 0.0, Vector.empty),
        ("schedulerHeapMb", 0.0, Vector.empty),
        ("workerHeapMb", 0.0, Vector.empty),
        ("diskMb", 0.0, Vector.empty)
      )
    }
  }
}

package replay.store

import java.nio.file.Files
import java.time.LocalDate
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.model.HourId

class DataLayoutSpec extends AnyWordSpec with Matchers {

  private val dataRoot = Files.createTempDirectory("replay-layout-spec")
  private val reportRoot = Files.createTempDirectory("replay-layout-spec-reports")
  // An hour before 10 o'clock, so the specs see that the hour keeps its leading zero.
  private val hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 7)
  private val session = "20261128-070000-aaaa"

  private val layout = {
    val settings = TestSettings.load(Map("dataRoot" -> dataRoot.toString, "reportRoot" -> reportRoot.toString))
    val adapter = mock(classOf[ReplayAdapter])
    doReturn("agent-a").when(adapter).name
    new DataLayout(replaySettings = settings, replayAdapter = adapter)
  }

  "DataLayout" should {
    "keep one pack per agent, day and hour in the store" in {
      Vector(layout.dataRoot, layout.storeRoot, layout.packDirectory(hour)) shouldBe Vector(
        dataRoot,
        dataRoot.resolve("store").resolve("agent-a"),
        dataRoot.resolve("store").resolve("agent-a").resolve("20261128").resolve("07")
      )
    }

    "build a pack in a staging folder of its session and hour" in {
      Vector(layout.stagingRoot, layout.stagingDirectory(session = session, hour = hour)) shouldBe Vector(
        dataRoot.resolve("staging"),
        dataRoot.resolve("staging").resolve(session).resolve("2026112807")
      )
    }

    "keep the results of a session in the folder of that session, one unit per hour" in {
      Vector(
        layout.sessionsRoot,
        layout.sessionDirectory(session),
        layout.unitDirectory(session = session, hour = hour)
      ) shouldBe Vector(
        dataRoot.resolve("sessions"),
        dataRoot.resolve("sessions").resolve(session),
        dataRoot.resolve("sessions").resolve(session).resolve("units").resolve("2026112807")
      )
    }

    "keep a pack of a few runs fetched by id with its session, not in the store" in {
      layout.adhocPackDirectory(session = session, hour = hour) shouldBe
        dataRoot.resolve("sessions").resolve(session).resolve("adhoc-pack").resolve("2026112807")
    }

    "put the log of a worker step into the folder of its hour" in {
      layout.stepLog(session = session, hour = hour, step = "sync") shouldBe
        dataRoot.resolve("sessions").resolve(session).resolve("units").resolve("2026112807").resolve("sync.log")
    }

    "put the progress file of a worker step next to its log" in {
      layout.progressFile(session = session, hour = hour, step = "sync") shouldBe
        dataRoot.resolve("sessions").resolve(session).resolve("units").resolve("2026112807")
          .resolve("sync-progress.json")
    }

    "put the screen of the live panel into the folder of its session" in {
      layout.panelFile(session) shouldBe dataRoot.resolve("sessions").resolve(session).resolve("panel.txt")
    }

    "put the report of a session under the report root" in {
      Vector(layout.reportRoot, layout.reportDirectory(session)) shouldBe Vector(
        reportRoot,
        reportRoot.resolve(session)
      )
    }

    "name the three files of a pack as the storage design does" in {
      Vector(DataLayout.RunsFile, DataLayout.IndexFile, DataLayout.ManifestFile) shouldBe
        Vector("runs.jsonl.gz", "runs.idx", "manifest.json")
    }
  }
}

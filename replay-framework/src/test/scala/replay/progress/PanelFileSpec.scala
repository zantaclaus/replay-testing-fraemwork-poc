package replay.progress

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.fixture.FixtureAdapter
import replay.store.DataLayout
import scala.jdk.CollectionConverters.IteratorHasAsScala
import scala.util.Using

class PanelFileSpec extends AnyWordSpec with Matchers {

  private val Screen =
    Vector("session 20261203-085112-0390 · 8 hours", "", "pulling     4 of 8 hours · 23.2 GB of rows")

  private final class Fixture {
    val dataRoot: Path = Files.createTempDirectory("replay-panel-file-spec")
    private val settings = TestSettings.load(Map("dataRoot" -> dataRoot.toString))
    val panelFile = new PanelFile(new DataLayout(replaySettings = settings, replayAdapter = new FixtureAdapter))

    def file(session: String): Path = dataRoot.resolve("sessions").resolve(session).resolve("panel.txt")

    // A screen that was written at a moment that the spec chooses.
    def written(session: String, atMs: Long): Unit = {
      panelFile.write(session = session, screen = Screen)
      Files.setLastModifiedTime(file(session), FileTime.fromMillis(atMs))
      ()
    }
  }

  "PanelFile" should {
    "write the screen of a session as plain text, and read it again with the time it was written" in {
      val fixture = new Fixture
      fixture.written(session = "first", atMs = 1796288389000L)

      Files.readString(fixture.file("first"), StandardCharsets.UTF_8) shouldBe
        "session 20261203-085112-0390 · 8 hours\n\npulling     4 of 8 hours · 23.2 GB of rows\n"
      fixture.panelFile.read("first") shouldBe
        Some(PanelRead(session = "first", screen = Screen, writtenAtMs = 1796288389000L))
    }

    "replace the screen in one step, and leave nothing else in the folder" in {
      val fixture = new Fixture
      fixture.panelFile.write(session = "first", screen = Screen)
      fixture.panelFile.write(session = "first", screen = Vector("ended       09:09:54"))

      fixture.panelFile.read("first").map(_.screen) shouldBe Some(Vector("ended       09:09:54"))
      Using.resource(Files.list(fixture.file("first").getParent)) { files =>
        files.iterator().asScala.map(_.getFileName.toString).toVector
      } shouldBe Vector("panel.txt")
    }

    "have no screen for a session that wrote none" in {
      val fixture = new Fixture
      Files.createDirectories(fixture.file("silent").getParent)

      fixture.panelFile.read("silent") shouldBe None
      fixture.panelFile.read("unknown") shouldBe None
    }

    "find the session that wrote its screen last" in {
      val fixture = new Fixture
      fixture.written(session = "first", atMs = 1796288389000L)
      fixture.written(session = "second", atMs = 1796288391000L)
      fixture.written(session = "third", atMs = 1796288390000L)
      Files.createDirectories(fixture.file("silent").getParent)

      fixture.panelFile.newest() shouldBe Some("second")
    }

    "find no session where none wrote a screen, or where no session ever ran" in {
      val fixture = new Fixture

      fixture.panelFile.newest() shouldBe None
      Files.createDirectories(fixture.file("silent").getParent)
      fixture.panelFile.newest() shouldBe None
    }

    "go on when the screen cannot be written" in {
      val fixture = new Fixture
      // A file stands where the folder of the session should be.
      Files.createDirectories(fixture.dataRoot.resolve("sessions"))
      Files.writeString(fixture.dataRoot.resolve("sessions").resolve("blocked"), "not a folder")

      fixture.panelFile.write(session = "blocked", screen = Screen)

      fixture.panelFile.read("blocked") shouldBe None
    }
  }
}

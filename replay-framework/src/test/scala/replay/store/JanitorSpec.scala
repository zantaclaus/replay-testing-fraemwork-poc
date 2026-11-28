package replay.store

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.model.HourId

class JanitorSpec extends AnyWordSpec with Matchers {

  private val MinuteMillis = 60L * 1000
  private val DayMillis = 24 * 60 * MinuteMillis
  private val PackBytes = 1002L

  private final class Fixture {
    private val settings = TestSettings.load(
      Map(
        "dataRoot" -> Files.createTempDirectory("replay-janitor-spec").toString,
        "reportRoot" -> Files.createTempDirectory("replay-janitor-spec-reports").toString
      )
    )
    private val adapter = mock(classOf[ReplayAdapter])
    doReturn("agent-a").when(adapter).name
    val layout = new DataLayout(settings, adapter)
    val janitor = new Janitor(settings, layout)

    private def age(path: Path, millis: Long): Unit = {
      Files.setLastModifiedTime(path, FileTime.fromMillis(System.currentTimeMillis() - millis))
      ()
    }

    def hour(key: String): HourId = HourId.parse(key).toOption.get

    // A pack of 1,002 bytes that was last used `unusedDays` ago.
    def pack(key: String, unusedDays: Int): Path = {
      val folder = layout.packDirectory(hour(key))
      Files.createDirectories(folder)
      Files.write(folder.resolve(DataLayout.RunsFile), new Array[Byte](1000))
      Files.writeString(folder.resolve(DataLayout.ManifestFile), "{}")
      age(path = folder.resolve(DataLayout.ManifestFile), millis = unusedDays * DayMillis)
      folder
    }

    def session(name: String, days: Int): Path = {
      val folder = layout.sessionDirectory(name)
      Files.createDirectories(folder)
      Files.writeString(folder.resolve(DataLayout.SessionFile), "{}")
      age(path = folder, millis = days * DayMillis)
      folder
    }

    // A report of 2 bytes that was written `days` ago, next to a file that is not a report.
    def report(name: String, days: Int): Path = {
      val folder = layout.reportDirectory(name)
      Files.createDirectories(folder)
      Files.writeString(folder.resolve(DataLayout.ReportFile), "{}")
      age(path = folder.resolve(DataLayout.ReportFile), millis = days * DayMillis)
      folder
    }

    def otherFolder(name: String): Path = {
      val folder = layout.reportRoot.resolve(name)
      Files.createDirectories(folder)
      Files.writeString(folder.resolve("index.html"), "<html></html>")
      folder
    }

    def staging(name: String, owner: Option[Long], minutes: Int): Path = {
      val folder = layout.stagingRoot.resolve(name)
      Files.createDirectories(folder)
      owner.foreach(pid => Files.writeString(folder.resolve(Janitor.OwnerFile), pid.toString))
      age(path = folder, millis = minutes * MinuteMillis)
      folder
    }
  }

  "Janitor" should {
    "remove sessions older than a week, packs unused for a week and staging of a dead process" in {
      val fixture = new Fixture
      val oldSession = fixture.session(name = "20261101-000000-aaaa", days = 8)
      val newSession = fixture.session(name = "20261127-000000-bbbb", days = 6)
      val unusedPack = fixture.pack(key = "2026110110", unusedDays = 8)
      val usedPack = fixture.pack(key = "2026112710", unusedDays = 1)
      val dead = fixture.staging(name = "dead", owner = Some(Long.MaxValue), minutes = 30)
      val mine = fixture.staging(name = "mine", owner = Some(ProcessHandle.current().pid()), minutes = 30)
      val starting = fixture.staging(name = "starting", owner = None, minutes = 1)

      // session.json is 2 bytes, a pack 1,002 bytes, the owner file of the dead process 19 bytes.
      fixture.janitor.sweep() shouldBe Cleaned(sessions = 1, packs = 1, stagingFolders = 1, bytes = 2 + PackBytes + 19)

      Vector(oldSession, unusedPack, dead).map(Files.exists(_)) shouldBe Vector(false, false, false)
      Vector(newSession, usedPack, mine, starting).map(Files.exists(_)) shouldBe Vector(true, true, true, true)
      fixture.janitor.sweep() shouldBe Cleaned.nothing
    }

    "keep a pack that a session has just used" in {
      val fixture = new Fixture
      val pack = fixture.pack(key = "2026110110", unusedDays = 30)

      fixture.janitor.markUsed(pack)

      fixture.janitor.sweep() shouldBe Cleaned.nothing
      Files.exists(pack) shouldBe true
    }

    "make room in the store by evicting the oldest hours outside the window" in {
      val fixture = new Fixture
      val packs = Vector("2026112710", "2026112711", "2026112712", "2026112713").map(key =>
        fixture.pack(key = key, unusedDays = 0)
      )
      val keep = Set(fixture.hour("2026112710"), fixture.hour("2026112713"))

      fixture.janitor.storeBytes shouldBe 4 * PackBytes
      fixture.janitor.makeRoom(bytes = 500, keep = keep) shouldBe Cleaned(
        sessions = 0,
        packs = 1,
        stagingFolders = 0,
        bytes = PackBytes
      )
      packs.map(Files.exists(_)) shouldBe Vector(true, false, true, true)

      // Only one more hour lies outside the window, so less is freed than was asked for.
      fixture.janitor.makeRoom(bytes = 5000, keep = keep) shouldBe Cleaned(
        sessions = 0,
        packs = 1,
        stagingFolders = 0,
        bytes = PackBytes
      )
      packs.map(Files.exists(_)) shouldBe Vector(true, false, false, true)
      fixture.janitor.makeRoom(bytes = 5000, keep = keep) shouldBe Cleaned.nothing
    }

    "delete one session, all sessions, or the store on request" in {
      val fixture = new Fixture
      val first = fixture.session(name = "20261127-000000-aaaa", days = 0)
      val second = fixture.session(name = "20261127-010000-bbbb", days = 0)
      val pack = fixture.pack(key = "2026112710", unusedDays = 0)

      fixture.janitor.deleteSession("20261127-000000-aaaa") shouldBe Cleaned(
        sessions = 1,
        packs = 0,
        stagingFolders = 0,
        bytes = 2
      )
      fixture.janitor.deleteSession("20261127-000000-aaaa") shouldBe Cleaned.nothing
      fixture.janitor.deleteSessions() shouldBe Cleaned(sessions = 1, packs = 0, stagingFolders = 0, bytes = 2)
      fixture.janitor.deleteStore() shouldBe Cleaned(sessions = 0, packs = 1, stagingFolders = 0, bytes = PackBytes)
      Vector(first, second, pack).map(Files.exists(_)) shouldBe Vector(false, false, false)
    }

    "delete a report when it is old or its session goes, and nothing else that lies next to the code" in {
      val fixture = new Fixture
      fixture.session(name = "20261127-000000-aaaa", days = 0)
      fixture.session(name = "20261127-010000-bbbb", days = 0)
      val oldReport = fixture.report(name = "20261101-000000-cccc", days = 8)
      val firstReport = fixture.report(name = "20261127-000000-aaaa", days = 0)
      val secondReport = fixture.report(name = "20261127-010000-bbbb", days = 0)
      val notAReport = fixture.otherFolder("jacoco")

      // session.json and report.json are 2 bytes each.
      fixture.janitor.sweep() shouldBe Cleaned(sessions = 0, packs = 0, stagingFolders = 0, bytes = 2)
      Vector(oldReport, firstReport, secondReport).map(Files.exists(_)) shouldBe Vector(false, true, true)

      fixture.janitor.deleteSession("20261127-000000-aaaa") shouldBe Cleaned(
        sessions = 1,
        packs = 0,
        stagingFolders = 0,
        bytes = 4
      )
      fixture.janitor.deleteSessions() shouldBe Cleaned(sessions = 1, packs = 0, stagingFolders = 0, bytes = 4)
      Vector(firstReport, secondReport, notAReport).map(Files.exists(_)) shouldBe Vector(false, false, true)
    }
  }
}

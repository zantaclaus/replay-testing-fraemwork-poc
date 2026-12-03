package replay.progress

import io.circe.syntax.EncoderOps
import java.nio.file.Files
import java.time.LocalDate
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.model.HourId
import replay.model.UnitProgress
import replay.store.DataLayout

class ProgressReaderSpec extends AnyWordSpec with Matchers {

  private val hour = HourId(date = LocalDate.of(2026, 11, 27), hour = 16)
  private val session = "20261128-091500-a3f1"
  private val progress = UnitProgress(
    step = "sync",
    hour = hour.key,
    pid = 48211L,
    at = 1796232430000L,
    phase = UnitProgress.Pulling,
    runsTotal = 0L,
    runsDone = 8000L,
    bytesDone = 1960488960L,
    rows = 61204L,
    bytes = 2172649472L
  )

  // A reader over an empty data root, and what the sync worker of the hour would have left there.
  private final class Fixture {
    private val adapter = mock(classOf[ReplayAdapter])
    doReturn("agent-a").when(adapter).name
    private val layout = new DataLayout(
      replaySettings = TestSettings.load(Map("dataRoot" -> Files.createTempDirectory("replay-reader-spec").toString)),
      replayAdapter = adapter
    )
    val reader = new ProgressReader(layout)

    def leave(content: String): Unit = {
      val file = layout.progressFile(session = session, hour = hour, step = "sync")
      Files.createDirectories(file.getParent)
      Files.writeString(file, content)
      ()
    }

    def read(pid: Long): Option[UnitProgress] = reader.read(session = session, hour = hour, step = "sync", pid = pid)
  }

  "ProgressReader" should {
    "read what the worker of the step reported last" in {
      val fixture = new Fixture
      fixture.leave(progress.asJson.noSpaces)

      fixture.read(pid = 48211L) shouldBe Some(progress)
    }

    "find nothing before the worker has written" in {
      new Fixture().read(pid = 48211L) shouldBe None
    }

    "find nothing in the file of another step" in {
      val fixture = new Fixture
      fixture.leave(progress.asJson.noSpaces)

      fixture.reader.read(session = session, hour = hour, step = "replay", pid = 48211L) shouldBe None
    }

    "ignore the file that an earlier worker of the hour left behind" in {
      val fixture = new Fixture
      fixture.leave(progress.asJson.noSpaces)

      fixture.read(pid = 48999L) shouldBe None
    }

    "ignore a file that is not whole, or that holds something else" in {
      val half = new Fixture
      val other = new Fixture
      half.leave(progress.asJson.noSpaces.take(40))
      other.leave("""{"step":"sync","runs":"many"}""")

      Vector(half.read(pid = 48211L), other.read(pid = 48211L)) shouldBe Vector(None, None)
    }
  }
}

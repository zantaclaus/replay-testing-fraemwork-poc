package replay.mock

import java.nio.file.Files
import java.nio.file.Path
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.model.ReplayError
import scala.jdk.CollectionConverters._
import scala.util.Using

class QuerySlotsSpec extends AnyWordSpec with Matchers {

  private val pid = ProcessHandle.current().pid()
  // A process that lives as long as this spec runs and is not this JVM: the one that started it.
  private val otherLivePid = ProcessHandle.current().parent().map[Long](_.pid()).orElse(pid)
  private val deadPid = Long.MaxValue
  // A slot of this JVM: its process id, then a number that no other slot of the JVM has.
  private val OwnSlot = s"$pid-\\d+"

  // A stand-in warehouse that allows 2 concurrent queries.
  private final class Fixture {
    private val dataRoot = Files.createTempDirectory("replay-query-slots-spec")
    private val settings =
      TestSettings.load(Map("dataRoot" -> dataRoot.toString, "mock.sourceModel.maxConcurrentQueries" -> "2"))
    val directory: Path = dataRoot.resolve("mock-warehouse").resolve("slots")
    val slots = new QuerySlots(settings)

    // The slots as a second injector of the same JVM would see them.
    def secondInstance: QuerySlots = new QuerySlots(settings)

    // The slot of a query that another worker JVM runs: a file named after the process that owns it.
    def slotOf(owner: Long): Path = {
      Files.createDirectories(directory)
      Files.createFile(directory.resolve(s"$owner-7"))
    }

    def slotFiles: Vector[String] =
      Using.resource(Files.list(directory))(_.iterator().asScala.toVector).map(_.getFileName.toString).sorted

    // The name of a slot that must have been given, in the folder of the slots.
    def nameOf(slot: Either[ReplayError, Path]): String = slot match {
      case Right(file) if file.getParent == directory => file.getFileName.toString
      case other => fail(s"expected a slot in $directory, got $other")
    }
  }

  "QuerySlots" should {
    "count no query before the first one" in {
      new Fixture().slots.active shouldBe 0
    }

    "give a slot, a file named after this process, while the cap is not passed" in {
      val fixture = new Fixture

      val held = Vector(fixture.slots.acquire(), fixture.slots.acquire()).map(fixture.nameOf)

      all(held) should fullyMatch regex OwnSlot
      held.distinct.size shouldBe 2
      fixture.slots.active shouldBe 2
      fixture.slotFiles shouldBe held.sorted
    }

    "refuse the query above the cap with the count and the cap, and hold no slot for it" in {
      val fixture = new Fixture
      val held = Vector(fixture.slots.acquire(), fixture.slots.acquire()).map(fixture.nameOf)

      fixture.slots.acquire() shouldBe
        Left(ReplayError.Io("stand-in warehouse refused the query: 3 concurrent queries, the cap is 2"))
      fixture.slots.active shouldBe 2
      fixture.slotFiles shouldBe held.sorted
    }

    "give a slot again when a running query has released its own" in {
      val fixture = new Fixture
      val first = fixture.slots.acquire()
      val second = fixture.nameOf(fixture.slots.acquire())

      first.foreach(fixture.slots.release)

      fixture.slots.active shouldBe 1
      val third = fixture.nameOf(fixture.slots.acquire())
      third should fullyMatch regex OwnSlot
      fixture.slotFiles shouldBe Vector(second, third).sorted
    }

    "count the queries of other worker JVMs against the cap" in {
      val fixture = new Fixture
      fixture.slotOf(otherLivePid)

      fixture.slots.active shouldBe 1
      fixture.nameOf(fixture.slots.acquire()) should fullyMatch regex OwnSlot
      fixture.slots.acquire() shouldBe
        Left(ReplayError.Io("stand-in warehouse refused the query: 3 concurrent queries, the cap is 2"))
    }

    "not count the slot of a process that died, and remove it" in {
      val fixture = new Fixture
      fixture.slotOf(deadPid)
      val own = fixture.nameOf(fixture.slots.acquire())

      fixture.slots.active shouldBe 1
      fixture.slotFiles shouldBe Vector(own)
      fixture.nameOf(fixture.slots.acquire()) should fullyMatch regex OwnSlot
    }

    "never give two instances in one JVM the same slot" in {
      val fixture = new Fixture

      val held = Vector(fixture.slots.acquire(), fixture.secondInstance.acquire()).map(fixture.nameOf)

      held.distinct.size shouldBe 2
      fixture.slots.active shouldBe 2
    }

    "take the release of a slot that is already gone" in {
      val fixture = new Fixture
      val slot = fixture.slots.acquire()

      slot.foreach(fixture.slots.release)
      slot.foreach(fixture.slots.release)

      fixture.slots.active shouldBe 0
    }

    "say why it cannot take a slot" in {
      val fixture = new Fixture
      // A plain file where the folder of the slots should be.
      Files.createDirectories(fixture.directory.getParent)
      Files.writeString(fixture.directory, "not a folder")

      fixture.slots.acquire() shouldBe
        Left(ReplayError.Io(s"stand-in warehouse cannot take a query slot: ${fixture.directory}"))
    }
  }
}

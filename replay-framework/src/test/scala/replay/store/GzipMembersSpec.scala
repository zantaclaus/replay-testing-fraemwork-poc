package replay.store

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.util.SplittableRandom
import java.util.zip.GZIPInputStream
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import scala.util.Using

class GzipMembersSpec extends AnyWordSpec with Matchers {

  private val payload = """{"item":9,"status":"priced","note":"made-up payload"}""".getBytes(StandardCharsets.UTF_8)

  private def membersAt(level: Int): GzipMembers =
    new GzipMembers(TestSettings.load(Map("store.gzipLevel" -> level.toString)))

  // The JDK reader checks the checksum and the length in the trailer of every member, so a wrong trailer fails here.
  private def gunzip(bytes: Array[Byte]): Vector[Byte] =
    Using.resource(new GZIPInputStream(new ByteArrayInputStream(bytes)))(_.readAllBytes()).toVector

  "GzipMembers" should {
    "make a member that plain gunzip reads back" in {
      gunzip(membersAt(6).member(payload)) shouldBe payload.toVector
    }

    "make members that form one valid gzip stream when they are put one after the other" in {
      val members = membersAt(6)
      val first = """{"runId":"r-1","input":""".getBytes(StandardCharsets.UTF_8)
      val last = "}\n".getBytes(StandardCharsets.UTF_8)

      gunzip(members.member(first) ++ members.member(payload) ++ members.member(last)) shouldBe
        (first ++ payload ++ last).toVector
    }

    "give the same member for the same data, whatever it compressed before" in {
      val members = membersAt(6)
      val fresh = members.member(payload).toVector
      members.member("something else in between".getBytes(StandardCharsets.UTF_8))

      members.member(payload).toVector shouldBe fresh
    }

    "make a valid member of no data at all" in {
      gunzip(membersAt(6).member(Array.emptyByteArray)) shouldBe Vector.empty
    }

    "keep every byte of data that does not fit its working buffer in one go" in {
      // Random bytes do not compress, so the compressed member is larger than the 64 KB buffer.
      val large = new Array[Byte](300 * 1024)
      new SplittableRandom(7L).nextBytes(large)

      gunzip(membersAt(6).member(large)) shouldBe large.toVector
    }

    "compress with the level of the settings" in {
      val repetitive = ("a made-up payload that repeats, " * 400).getBytes(StandardCharsets.UTF_8)
      val stored = membersAt(0).member(repetitive)
      val packed = membersAt(9).member(repetitive)

      Vector(gunzip(stored), gunzip(packed)) shouldBe Vector(repetitive.toVector, repetitive.toVector)
      stored.length should be > repetitive.length
      packed.length should be < repetitive.length / 10
    }
  }
}

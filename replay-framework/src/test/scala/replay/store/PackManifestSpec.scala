package replay.store

import io.circe.jawn.decode
import io.circe.literal.JsonStringContext
import io.circe.syntax.EncoderOps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class PackManifestSpec extends AnyWordSpec with Matchers {

  private val manifest = PackManifest(
    schemaVersion = PackManifest.SchemaVersion,
    agent = "fixture",
    hour = "2026112807",
    runs = 21000L,
    rawBytes = 5400000L,
    packBytes = 1200000L,
    queries = 11L,
    syncMs = 93000L,
    createdAt = "2026-11-28T09:15:30.123Z"
  )

  "PackManifest" should {
    "give the compression ratio as raw bytes per pack byte" in {
      manifest.compressionRatio shouldBe 4.5
    }

    "give a compression ratio of 0 for a pack without bytes" in {
      manifest.copy(packBytes = 0L).compressionRatio shouldBe 0.0
      manifest.copy(rawBytes = 0L, packBytes = 0L).compressionRatio shouldBe 0.0
    }

    "be written as the manifest.json of its pack" in {
      manifest.asJson shouldBe json"""{
        "schemaVersion": 1,
        "agent": "fixture",
        "hour": "2026112807",
        "runs": 21000,
        "rawBytes": 5400000,
        "packBytes": 1200000,
        "queries": 11,
        "syncMs": 93000,
        "createdAt": "2026-11-28T09:15:30.123Z"
      }"""
    }

    "be read back from what it writes" in {
      decode[PackManifest](manifest.asJson.spaces2) shouldBe Right(manifest)
    }

    "fail to read a manifest without its run count, and say where" in {
      val written = manifest.asJson.mapObject(_.remove("runs"))

      written.as[PackManifest].left.map(_.getMessage) shouldBe Left("DecodingFailure at .runs: Missing required field")
    }
  }
}

package replay.model

import io.circe.jawn.decode
import io.circe.syntax.EncoderOps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class UnitProgressSpec extends AnyWordSpec with Matchers {

  private val progress = UnitProgress(
    step = "sync",
    hour = "2026112716",
    pid = 48211L,
    at = 1796232430000L,
    phase = UnitProgress.Pulling,
    runsTotal = 0L,
    runsDone = 8000L,
    bytesDone = 1960488960L,
    rows = 61204L,
    bytes = 2172649472L
  )

  // S2: counts, an hour key and fixed words. Nothing here could hold a payload or a run id.
  private val json = """{"step":"sync","hour":"2026112716","pid":48211,"at":1796232430000,"phase":"pulling",""" +
    """"runsTotal":0,"runsDone":8000,"bytesDone":1960488960,"rows":61204,"bytes":2172649472}"""

  "UnitProgress" should {
    "be written as one line of counts, an hour key and fixed words" in {
      progress.asJson.noSpaces shouldBe json
    }

    "be read back as it was written" in {
      decode[UnitProgress](json) shouldBe Right(progress)
    }

    "name the phases of a step with fixed words" in {
      Vector(UnitProgress.Starting, UnitProgress.Pulling, UnitProgress.Replaying, UnitProgress.Finishing) shouldBe
        Vector("starting", "pulling", "replaying", "finishing")
    }
  }
}

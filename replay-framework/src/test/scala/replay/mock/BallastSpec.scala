package replay.mock

import io.circe.Json
import io.circe.jawn.parse
import java.util.SplittableRandom
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class BallastSpec extends AnyWordSpec with Matchers {

  private val Kb = 1024
  private val Draws = 20000

  private def sizes(seed: Long, meanKb: Int, count: Int): Vector[Int] = {
    val random = new SplittableRandom(seed)
    Vector.fill(count)(Ballast.sizeBytes(random = random, meanKb = meanKb))
  }

  private def elements(text: String): Vector[Json] =
    parse(text).toOption.flatMap(_.asArray).getOrElse(fail(s"not a JSON array: ${text.take(80)}"))

  "Ballast" should {
    "draw sizes that average the wanted mean" in {
      val drawn = sizes(seed = 1L, meanKb = 54, count = Draws)

      drawn.map(_.toDouble).sum / Draws / Kb shouldBe 54.0 +- 1.5
    }

    "draw sizes with the long tail of real payloads: a 99th percentile of about 221 KB at a mean of 54 KB" in {
      val drawn = sizes(seed = 1L, meanKb = 54, count = Draws).sorted

      drawn(Draws * 99 / 100).toDouble / Kb shouldBe 221.0 +- 15.0
    }

    "never draw a size below 2 KB or above 2.5 MB" in {
      val small = sizes(seed = 1L, meanKb = 1, count = 2000)
      val large = sizes(seed = 1L, meanKb = 100000, count = 2000)

      Vector(small.min, large.max) shouldBe Vector(2 * Kb, 2500 * Kb)
    }

    "draw the same sizes from the same seed, and other sizes from another seed" in {
      val drawn = sizes(seed = 9L, meanKb = 54, count = 100)

      sizes(seed = 9L, meanKb = 54, count = 100) shouldBe drawn
      sizes(seed = 10L, meanKb = 54, count = 100) should not be drawn
    }

    "make a JSON array that is the wanted size, or longer by less than one record" in {
      val overshoots = Vector(2, 54, 221).map { kb =>
        Ballast.jsonArray(random = new SplittableRandom(3L), bytes = kb * Kb).length - kb * Kb
      }

      all(overshoots) should (be >= 0 and be < 128)
    }

    "fill the array with records of one shape" in {
      val records = elements(Ballast.jsonArray(random = new SplittableRandom(3L), bytes = 54 * Kb))

      records.size should be > 400
      records.map(_.asObject.map(_.keys.toVector)).distinct shouldBe
        Vector(Some(Vector("key", "text", "amount", "on", "tags")))
    }

    "make the same filler from the same seed, and other filler from another seed" in {
      val made = Ballast.jsonArray(random = new SplittableRandom(3L), bytes = 4 * Kb)

      Ballast.jsonArray(random = new SplittableRandom(3L), bytes = 4 * Kb) shouldBe made
      Ballast.jsonArray(random = new SplittableRandom(4L), bytes = 4 * Kb) should not be made
    }

    "make an empty array when no filler is wanted" in {
      Ballast.jsonArray(random = new SplittableRandom(3L), bytes = 0) shouldBe "[]"
    }
  }
}

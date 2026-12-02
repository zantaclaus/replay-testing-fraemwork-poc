package replay.mock

import java.util.SplittableRandom
import scala.annotation.tailrec

// Filler that gives a synthetic state the size and the look of a real one (average 54 KB, P99 221 KB, max 2.5 MB).
object Ballast {
  private val Sigma = 0.716
  private val MaxBytes = 2500 * 1024
  private val MinBytes = 2 * 1024
  private val PoolSize = 2048

  private val Words = Vector(
    "alpha",
    "bravo",
    "charlie",
    "delta",
    "echo",
    "foxtrot",
    "golf",
    "hotel",
    "india",
    "juliet",
    "kilo",
    "lima",
    "mike",
    "november",
    "oscar",
    "papa",
    "quebec",
    "romeo",
    "sierra",
    "tango",
    "uniform",
    "victor",
    "whiskey",
    "xray",
    "yankee",
    "zulu",
    "pending",
    "active",
    "closed",
    "review",
    "queued",
    "manual",
    "auto",
    "retry"
  )

  private val pool: Vector[String] = {
    val random = new SplittableRandom(7L)
    Vector.fill(PoolSize) {
      val words = Vector.fill(2 + random.nextInt(3))(Words(random.nextInt(Words.size))).mkString(" ")
      s"""{"key":"attr-${random.nextInt(900) + 100}","text":"$words","amount":${random.nextInt(100000)}.${random
          .nextInt(90) + 10},"on":${random.nextBoolean()},"tags":["t${random.nextInt(40)}","g${random.nextInt(12)}"]}"""
    }
  }

  // A log-normal size with the given mean, which reproduces the long tail of real payload sizes.
  def sizeBytes(random: SplittableRandom, meanKb: Int): Int = {
    val median = meanKb * 1024 / math.exp(Sigma * Sigma / 2)
    math.max(MinBytes, math.min(MaxBytes, (median * math.exp(Sigma * random.nextGaussian())).toInt))
  }

  // A JSON array of about `bytes` bytes.
  def jsonArray(random: SplittableRandom, bytes: Int): String = {
    @tailrec
    def fill(text: StringBuilder): StringBuilder =
      if (text.length < bytes) {
        if (text.length > 1) text += ','
        fill(text ++= pool(random.nextInt(PoolSize)))
      } else text
    (fill(new StringBuilder(bytes + 256) += '[') += ']').result()
  }
}

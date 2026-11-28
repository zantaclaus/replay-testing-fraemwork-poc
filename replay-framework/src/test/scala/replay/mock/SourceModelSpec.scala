package replay.mock

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings

class SourceModelSpec extends AnyWordSpec with Matchers {

  private val model = new SourceModel(TestSettings.load())

  private def totalRunsPerSecond(batch: Int, streams: Int): Double =
    streams * batch / (model.fetchMs(runs = batch, activeStreams = streams) / 1000)

  "SourceModel" should {
    "reproduce the measured throughput of 1, 2 and 4 streams with 500 runs per batch" in {
      totalRunsPerSecond(batch = 500, streams = 1) shouldBe 48.0 +- 1.0
      totalRunsPerSecond(batch = 500, streams = 2) shouldBe 68.0 +- 1.5
      totalRunsPerSecond(batch = 500, streams = 4) shouldBe 92.0 +- 2.0
    }

    "make a batch of 250 runs about twice as slow per run as a batch of 500" in {
      val perRunAt250 = model.fetchMs(runs = 250, activeStreams = 1) / 250
      val perRunAt500 = model.fetchMs(runs = 500, activeStreams = 1) / 500
      perRunAt250 / perRunAt500 shouldBe 1.8 +- 0.1
    }

    "keep the total throughput flat beyond the measured stream counts" in {
      totalRunsPerSecond(batch = 500, streams = 8) shouldBe totalRunsPerSecond(batch = 500, streams = 4) +- 0.5
    }
  }
}

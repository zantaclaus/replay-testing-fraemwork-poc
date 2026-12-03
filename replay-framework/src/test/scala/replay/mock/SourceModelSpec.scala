package replay.mock

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.model.HourId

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

    "send nothing during the fixed cost of a query, and then the runs at an even pace" in {
      // 8.3 s of fixed cost and 4.2 ms per run, for one stream. A run arrives when a query for the runs before it
      // would have ended.
      Vector(0, 1, 500, 1000).map(position => model.arrivalMs(position = position, activeStreams = 1)) shouldBe
        Vector(8300.0, 8304.2, 10400.0, 12500.0)
      model.arrivalMs(position = 2000, activeStreams = 1) shouldBe model.fetchMs(runs = 2000, activeStreams = 1)
    }

    "slow the arrival of the runs down like the query itself when more streams run" in {
      model.arrivalMs(position = 1000, activeStreams = 4) shouldBe 12500.0 * 2.09
    }

    "hold no hour unless one is chosen" in {
      val hour = HourId.parse("2026112716").toOption.get

      Vector(0L, 4000L).map(index => model.stallMs(hour = hour, index = index)) shouldBe Vector(0L, 0L)
    }

    "hold the chosen hour before the chosen run, for the chosen time in real seconds" in {
      val hour = HourId.parse("2026112716").toOption.get
      val holding = new SourceModel(
        TestSettings.load(
          Map(
            "mock.sourceModel.stallHour" -> "2026112716",
            "mock.sourceModel.stallAfterRuns" -> "4000",
            "mock.sourceModel.stallSeconds" -> "180",
            "mock.sourceModel.timeScale" -> "0"
          )
        )
      )

      Vector(
        holding.stallMs(hour = hour, index = 3999L),
        holding.stallMs(hour = hour, index = 4000L),
        holding.stallMs(hour = hour, index = 4001L),
        holding.stallMs(hour = hour.next, index = 4000L)
      ) shouldBe Vector(0L, 180000L, 0L, 0L)
    }
  }
}

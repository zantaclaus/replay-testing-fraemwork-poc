package replay.config

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.ReplayError

class ReplayOptionsSpec extends AnyWordSpec with Matchers {

  "ReplayOptions" should {
    "read command options and setting overrides" in {
      val parsed =
        ReplayOptions.parse(Seq("--agent=sample", "--days=14", "--warehouseQueries=2", "--mock.runsPerHour=500"))

      parsed shouldBe Right(
        ReplayOptions(Map("agent" -> "sample", "days" -> "14", "warehouseQueries" -> "2", "mock.runsPerHour" -> "500"))
      )
      parsed.map(_.settingOverrides) shouldBe Right(
        Map("replay.warehouse.maxConcurrentQueries" -> "2", "replay.mock.runsPerHour" -> "500")
      )
    }

    "read the progress options by their short names" in {
      ReplayOptions
        .parse(Seq("--progressSeconds=10", "--stalledAfterSeconds=45", "--progressStyle=bars"))
        .map(_.settingOverrides) shouldBe
        Right(
          Map(
            "replay.progress.intervalSeconds" -> "10",
            "replay.progress.stalledAfterSeconds" -> "45",
            "replay.progress.style" -> "bars"
          )
        )
    }

    "refuse an option that looks like a secret" in {
      ReplayOptions.parse(Seq("--agent=sample", "--warehousePassword=hunter2")) shouldBe Left(
        ReplayError.Setup(
          "option 'warehousePassword' looks like a secret. The warehouse login comes from the environment only"
        )
      )
      ReplayOptions.parse(Seq("--api.key=abc")) shouldBe Left(
        ReplayError.Setup("option 'api.key' looks like a secret. The warehouse login comes from the environment only")
      )
    }

    "refuse an option it does not know" in {
      ReplayOptions.parse(Seq("--bogus=1")) shouldBe Left(ReplayError.Setup("unknown option -Preplay.bogus"))
    }
  }
}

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

    "read the two progress options by their short names" in {
      ReplayOptions.parse(Seq("--progressSeconds=10", "--stalledAfterSeconds=45")).map(_.settingOverrides) shouldBe
        Right(Map("replay.progress.intervalSeconds" -> "10", "replay.progress.stalledAfterSeconds" -> "45"))
    }

    "take what the Gradle tasks add about the way Gradle was started, and pass none of it on as a setting" in {
      val parsed = ReplayOptions.parse(Seq("--gradleConsole=Plain", "--gradleLogLevel=QUIET"))

      parsed shouldBe Right(ReplayOptions(Map("gradleConsole" -> "Plain", "gradleLogLevel" -> "QUIET")))
      parsed.map(_.settingOverrides) shouldBe Right(Map.empty)
    }

    "know what the engineer asked for, without what the Gradle tasks add" in {
      ReplayOptions(
        Map(
          "agent" -> "sample",
          "days" -> "14",
          "gradleConsole" -> "Auto",
          "gradleLogLevel" -> "LIFECYCLE"
        )
      ).fromEngineer shouldBe Map("agent" -> "sample", "days" -> "14")
    }

    "say that a screen can be drawn in place only under a quiet Gradle with the plain console" in {
      def drawsInPlace(console: String, logLevel: String): Boolean =
        ReplayOptions(Map("gradleConsole" -> console, "gradleLogLevel" -> logLevel)).drawsInPlace

      Vector(
        drawsInPlace(console = "Plain", logLevel = "QUIET"),
        drawsInPlace(console = "plain", logLevel = "quiet"),
        drawsInPlace(console = "Auto", logLevel = "QUIET"),
        drawsInPlace(console = "Rich", logLevel = "QUIET"),
        drawsInPlace(console = "Plain", logLevel = "LIFECYCLE")
      ) shouldBe Vector(true, true, false, false, false)
    }

    "not draw in place for a command that no Gradle task started, because it cannot know its terminal" in {
      Vector(
        ReplayOptions(Map("agent" -> "sample")),
        ReplayOptions(Map("gradleConsole" -> "Plain")),
        ReplayOptions(Map("gradleLogLevel" -> "QUIET"))
      ).map(_.drawsInPlace) shouldBe Vector(false, false, false)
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

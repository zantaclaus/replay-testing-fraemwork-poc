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
      val parsed =
        ReplayOptions.parse(Seq("--gradleProject=:sample-agent", "--gradleConsole=Plain", "--gradleLogLevel=QUIET"))

      parsed shouldBe Right(
        ReplayOptions(Map("gradleProject" -> ":sample-agent", "gradleConsole" -> "Plain", "gradleLogLevel" -> "QUIET"))
      )
      parsed.map(_.settingOverrides) shouldBe Right(Map.empty)
    }

    "know what the engineer asked for, without what the Gradle tasks add" in {
      ReplayOptions(
        Map(
          "agent" -> "sample",
          "days" -> "14",
          "gradleProject" -> ":sample-agent",
          "gradleConsole" -> "Auto",
          "gradleLogLevel" -> "LIFECYCLE"
        )
      ).fromEngineer shouldBe Map("agent" -> "sample", "days" -> "14")
    }

    "say that a screen can be drawn in place only under a quiet Gradle with the plain console, or without Gradle" in {
      def drawsInPlace(console: String, logLevel: String): Boolean =
        ReplayOptions(Map("gradleConsole" -> console, "gradleLogLevel" -> logLevel)).drawsInPlace

      drawsInPlace(console = "Plain", logLevel = "QUIET") shouldBe true
      drawsInPlace(console = "Auto", logLevel = "QUIET") shouldBe false
      drawsInPlace(console = "Rich", logLevel = "QUIET") shouldBe false
      drawsInPlace(console = "Plain", logLevel = "LIFECYCLE") shouldBe false
      ReplayOptions(Map("agent" -> "sample")).drawsInPlace shouldBe true
    }

    "give the command that shows the live panel, for the same module, agent and data root" in {
      ReplayOptions(
        Map("gradleProject" -> ":sample-agent", "agent" -> "sample", "from" -> "2026112712", "workers" -> "2")
      ).watchCommand shouldBe "./gradlew -q --console=plain :sample-agent:replayWatch -Preplay.agent=sample"
      ReplayOptions(
        Map("gradleProject" -> ":", "agent" -> "sample", "dataRoot" -> "/tmp/replay-try")
      ).watchCommand shouldBe
        "./gradlew -q --console=plain :replayWatch -Preplay.agent=sample -Preplay.dataRoot=/tmp/replay-try"
      ReplayOptions(Map("agent" -> "sample")).watchCommand shouldBe
        "./gradlew -q --console=plain replayWatch -Preplay.agent=sample"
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

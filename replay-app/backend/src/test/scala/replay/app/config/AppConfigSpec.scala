package replay.app.config

import com.typesafe.config.ConfigFactory
import java.time.ZoneId
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class AppConfigSpec extends AnyWordSpec with Matchers {

  // The defaults of reference.conf, with these keys on top of them.
  private def settings(overrides: String): Either[String, AppConfig] =
    AppConfig.from(ConfigFactory.parseString(overrides).withFallback(ConfigFactory.load()))

  "AppConfig" should {
    "read the defaults of reference.conf" in {
      val config = settings("").fold(problem => fail(problem), identity)

      config.host shouldBe "127.0.0.1"
      config.port shouldBe 8080
      config.userName shouldBe "Demo User"
      config.productionZone shouldBe ZoneId.of("UTC")
      config.staticDir shouldBe None
      config.replayOptions shouldBe Map("source" -> "synthetic", "mock.runsPerHour" -> "400", "mock.payloadKb" -> "4")
    }

    "take the name of the user from its setting, without the spaces around it" in {
      settings("""replayApp.user.name = "  Jo Park  """").map(_.userName) shouldBe Right("Jo Park")
    }

    "refuse a user name that is empty or does not fit its column" in {
      settings("""replayApp.user.name = "   """") shouldBe Left("bad settings: user.name must not be empty")
      settings(s"""replayApp.user.name = "${"x" * 201}"""") shouldBe
        Left("bad settings: user.name must have 200 characters at most")
      settings(s"""replayApp.user.name = "${"x" * 200}"""").map(_.userName.length) shouldBe Right(200)
    }

    "say which setting is wrong" in {
      val problem = settings("""replayApp.port = "not a number"""").swap.getOrElse("")

      problem should startWith("bad settings: ")
      problem should include("port has type STRING rather than NUMBER")
    }
  }
}

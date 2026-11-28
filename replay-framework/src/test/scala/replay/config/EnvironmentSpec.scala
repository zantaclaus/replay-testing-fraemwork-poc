package replay.config

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class EnvironmentSpec extends AnyWordSpec with Matchers {

  private val environment = new Environment

  "Environment" should {
    "give the value of a variable of the process" in {
      // PATH is the one variable that every machine sets, and its value is not a secret.
      environment.get("PATH") shouldBe Some(System.getenv("PATH"))
    }

    "give nothing for a variable that is not set" in {
      environment.get("REPLAY_SPEC_VARIABLE_THAT_NOBODY_SETS") shouldBe None
    }
  }
}

package replay.mock

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.fixture.FixtureSyntheticAgent
import replay.model.ReplayError

class SyntheticAgentSpec extends AnyWordSpec with Matchers {

  "SyntheticAgent" should {
    "find the agent that is registered under a name" in {
      SyntheticAgent.find("fixture").map(_.getClass) shouldBe Right(classOf[FixtureSyntheticAgent])
    }

    "name the agent it looked for when none is registered under that name" in {
      SyntheticAgent.find("nobody") shouldBe
        Left(ReplayError.Setup("no synthetic agent named 'nobody' is registered for the stand-in warehouse"))
    }

    "take the name as it is written, capitals included" in {
      SyntheticAgent.find("Fixture") shouldBe
        Left(ReplayError.Setup("no synthetic agent named 'Fixture' is registered for the stand-in warehouse"))
    }
  }
}

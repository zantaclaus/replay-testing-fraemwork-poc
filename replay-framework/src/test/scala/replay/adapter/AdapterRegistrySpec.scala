package replay.adapter

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.fixture.FixtureAdapter
import replay.model.ReplayError

class AdapterRegistrySpec extends AnyWordSpec with Matchers {

  "AdapterRegistry" should {
    "find the adapter that is registered under a name" in {
      AdapterRegistry.find("fixture").map(adapter => adapter.getClass -> adapter.name) shouldBe
        Right(classOf[FixtureAdapter] -> "fixture")
    }

    "refuse a name that no adapter has, and list the registered adapters" in {
      AdapterRegistry.find("nobody") shouldBe Left(
        ReplayError.Setup("no adapter named 'nobody'. Registered adapters: fixture")
      )
    }

    "refuse a name that differs in case" in {
      AdapterRegistry.find("Fixture") shouldBe Left(
        ReplayError.Setup("no adapter named 'Fixture'. Registered adapters: fixture")
      )
    }
  }
}

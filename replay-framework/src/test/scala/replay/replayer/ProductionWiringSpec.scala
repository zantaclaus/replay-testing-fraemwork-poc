package replay.replayer

import com.google.inject.Module
import com.google.inject.Provider
import com.google.inject.util.Modules
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.spy
import org.mockito.Mockito.verify
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.BoundaryFake
import replay.config.ReplaySettings
import replay.fixture.FakePriceClient
import replay.fixture.FixtureAdapter
import replay.fixture.HttpPriceClient
import replay.fixture.PriceClient
import replay.fixture.PricingHandler
import replay.fixture.PricingInputMapper
import replay.model.ReplayError
import replay.recording.CallMatcher
import replay.recording.CurrentRecording
import replay.wiring.EngineWiring
import scala.concurrent.ExecutionContext

class ProductionWiringSpec extends AnyWordSpec with Matchers {

  private val path = new FixtureAdapter().taskPath

  private final class Fixture(settings: ReplaySettings) {
    val adapter: FixtureAdapter = spy(new FixtureAdapter)
    val firstRecording = new CurrentRecording(new CallMatcher(settings))
    val secondRecording = new CurrentRecording(new CallMatcher(settings))
    val currentRecordingProvider: Provider[CurrentRecording] = mock(classOf[Provider[CurrentRecording]])
    doReturn(firstRecording, secondRecording).when(currentRecordingProvider).get()

    val wiring = new ProductionWiring(
      replayAdapter = adapter,
      replaySettings = settings,
      engineWiring = new EngineWiring,
      currentRecordingProvider = currentRecordingProvider
    )

    def built(): ReplayWiring = wiring.build() match {
      case Right(built) => built
      case Left(error) => fail(error.message)
    }
  }

  private def fixture(): Fixture = new Fixture(TestSettings.load())

  "ProductionWiring" should {
    "build the production object graph of the agent, with the fake in the place of the real client" in {
      val wired = fixture()
      val built = wired.built()

      (
        built.recording,
        built.injector.getInstance(classOf[CurrentRecording]),
        built.injector.getInstance(classOf[PriceClient]).getClass,
        built.injector.getInstance(classOf[PricingHandler]).getClass
      ) shouldBe ((wired.firstRecording, wired.firstRecording, classOf[FakePriceClient], classOf[PricingHandler]))
    }

    "refuse a new path that Guice cannot build, before any run" in {
      val wired = fixture()
      // A production module that binds no price client, and an adapter that gives no fake for it.
      val withoutPriceClient: Module = binder => {
        binder.bind(classOf[ExecutionContext]).toInstance(ExecutionContext.global)
        ()
      }
      doReturn(withoutPriceClient).when(wired.adapter).productionModule
      doReturn(Seq.empty).when(wired.adapter).boundaryFakes

      wired.wiring.build() match {
        case Left(error: ReplayError.Setup) =>
          error.message should startWith("the new path of 'fixture' cannot be built: ")
          error.message should include("PriceClient")
        case other => fail(s"expected a setup error, got $other")
      }
    }

    "make a fake one object for the whole graph" in {
      val injector = fixture().built().injector

      injector.getInstance(classOf[PriceClient]) should be theSameInstanceAs injector.getInstance(classOf[PriceClient])
    }

    "give every build its own recording and its own object graph" in {
      val wired = fixture()
      val first = wired.built()
      val second = wired.built()

      (first.recording, second.recording) shouldBe ((wired.firstRecording, wired.secondRecording))
      first.injector.getInstance(classOf[PriceClient]) should not be
        theSameInstanceAs(second.injector.getInstance(classOf[PriceClient]))
    }

    "refuse a boundary that has no fake, and name it" in {
      val wired = fixture()
      doReturn(Seq.empty).when(wired.adapter).boundaryFakes

      wired.wiring.build() shouldBe Left(
        ReplayError.Setup(
          "boundary without a fake: replay.fixture.HttpPriceClient, replay.fixture.PriceClient. " +
            "Add a fake to the adapter"
        )
      )
    }

    "take what a boundary is from the suffixes in the settings" in {
      val wired = new Fixture(TestSettings.load().copy(boundarySuffixes = Vector("Mapper")))

      wired.wiring.build() shouldBe Left(
        ReplayError.Setup(
          "boundary without a fake: replay.fixture.PricingInputMapper, replay.fixture.PricingOutputMapper. " +
            "Add a fake to the adapter"
        )
      )
    }

    "refuse a fake that does not implement its boundary, and a boundary that is not an interface" in {
      val wired = fixture()
      doReturn(
        Seq(
          BoundaryFake(boundary = classOf[PriceClient], fake = classOf[PricingInputMapper]),
          BoundaryFake(boundary = classOf[HttpPriceClient], fake = classOf[HttpPriceClient])
        )
      ).when(wired.adapter).boundaryFakes

      wired.wiring.build() shouldBe Left(
        ReplayError.Setup(
          "replay.fixture.PricingInputMapper must implement the interface replay.fixture.PriceClient; " +
            "replay.fixture.HttpPriceClient must implement the interface replay.fixture.HttpPriceClient"
        )
      )
      verify(wired.currentRecordingProvider, never()).get()
    }

    "refuse a task path that is not made of engine types, before anything is built" in {
      val wired = fixture()
      doReturn(path.copy(handler = classOf[PricingInputMapper])).when(wired.adapter).taskPath

      wired.wiring.build() shouldBe
        Left(ReplayError.Setup("replay.fixture.PricingInputMapper does not implement TaskHandler"))
      verify(wired.currentRecordingProvider, never()).get()
    }

    "say which agent's production wiring cannot be built, and why" in {
      val wired = fixture()
      // Without the agent's own module nothing gives the fake its execution context.
      doReturn(Modules.EMPTY_MODULE).when(wired.adapter).productionModule

      wired.wiring.build() match {
        case Left(error: ReplayError.Setup) =>
          error.message should startWith("the production wiring of 'fixture' cannot be built: ")
          error.message should include("No implementation for ExecutionContext was bound")
        case other => fail(s"expected a refused wiring, got $other")
      }
    }
  }
}

package replay.wiring

import com.google.inject.Injector
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AsyncWordSpec
import replay.engine.TaskOutcome
import replay.fixture.FixtureAdapter
import replay.fixture.OrderLine
import replay.fixture.OrderState
import replay.fixture.PricedLine
import replay.fixture.PricingHandler
import replay.fixture.PricingInput
import replay.fixture.PricingInputMapper
import replay.fixture.PricingOutput
import replay.fixture.PricingOutputMapper
import replay.model.ReplayError
import scala.concurrent.Future

class EngineWiringSpec extends AsyncWordSpec with Matchers {

  private val wiring = new EngineWiring
  private val path = new FixtureAdapter().taskPath

  private val line = OrderLine(workItemId = 1001L, sku = "sku-1", units = 3, total = None, status = OrderLine.New)
  private val state = OrderState(Vector(line))
  private val input = PricingInput(Vector(line))
  private val pricedState = OrderState(Vector(line.copy(total = Some(600), status = OrderLine.Priced)))

  private val priced: Future[(TaskOutcome, Option[PricingOutput])] = Future.successful(
    TaskOutcome.Proceed("priced") ->
      Some(PricingOutput(Vector(PricedLine(workItemId = 1001L, total = Some(600), status = OrderLine.Priced))))
  )
  private val busy: Future[(TaskOutcome, Option[PricingOutput])] =
    Future.successful(TaskOutcome.Retry("the price service is busy") -> None)

  // The mappers are the real ones of the fixture agent. Only the handler is told what to answer.
  private final class Fixture {
    val handler: PricingHandler = mock(classOf[PricingHandler])
    private val injector = mock(classOf[Injector])
    doReturn(new PricingInputMapper).when(injector).getInstance(classOf[PricingInputMapper])
    doReturn(handler).when(injector).getInstance(classOf[PricingHandler])
    doReturn(new PricingOutputMapper).when(injector).getInstance(classOf[PricingOutputMapper])

    def run(maxRetries: Int): Future[TaskRun[OrderState]] =
      wiring.runTask(injector = injector, path = path.copy(maxRetries = maxRetries), state = state)
  }

  "EngineWiring" should {
    "accept a task path whose classes implement the engine types" in {
      wiring.checkTypes(path) shouldBe Right(())
    }

    "refuse a task path whose classes do not implement the engine types, and name every one" in {
      val wrong = path.copy(
        inputMapper = classOf[PricingHandler],
        handler = classOf[PricingOutputMapper],
        outputMapper = classOf[String]
      )

      wiring.checkTypes(wrong) shouldBe Left(
        ReplayError.Setup(
          "replay.fixture.PricingHandler does not implement TaskInputMapper; " +
            "replay.fixture.PricingOutputMapper does not implement TaskHandler; " +
            "java.lang.String does not implement TaskOutputMapper"
        )
      )
    }

    "give the three classes of a task path as the roots of its dependency graph" in {
      wiring.roots(path) shouldBe
        Vector(classOf[PricingInputMapper], classOf[PricingHandler], classOf[PricingOutputMapper])
    }

    "fail the task, not the caller, when an object of the new path cannot be built" in {
      val injector = mock(classOf[Injector])
      doReturn(new PricingInputMapper).when(injector).getInstance(classOf[PricingInputMapper])
      doThrow(new IllegalStateException("no price client is bound")).when(injector).getInstance(classOf[PricingHandler])

      wiring.runTask(injector = injector, path = path, state = state).failed.map { error =>
        (error.getClass, error.getMessage) shouldBe ((classOf[IllegalStateException], "no price client is bound"))
      }
    }

    "run the input mapper, the handler and the output mapper, and give the new state" in {
      val fixture = new Fixture
      doReturn(priced).when(fixture.handler).handle(input)

      fixture.run(maxRetries = 1).map(_ shouldBe TaskRun(outcome = "Proceed", attempts = 1, state = pricedState))
    }

    "leave the state as it was when the handler gives no output" in {
      val fixture = new Fixture
      doReturn(Future.successful(TaskOutcome.Fail("no price") -> None)).when(fixture.handler).handle(input)

      fixture.run(maxRetries = 1).map(_ shouldBe TaskRun(outcome = "Fail", attempts = 1, state = state))
    }

    "run the handler again when it asks for a retry" in {
      val fixture = new Fixture
      doReturn(busy, priced).when(fixture.handler).handle(input)

      fixture.run(maxRetries = 1).map(_ shouldBe TaskRun(outcome = "Proceed", attempts = 2, state = pricedState))
    }

    "stop once the retries of the task path are used up, and give the last outcome" in {
      val fixture = new Fixture
      doReturn(busy).when(fixture.handler).handle(input)

      fixture.run(maxRetries = 2).map { taskRun =>
        verify(fixture.handler, times(3)).handle(input)
        taskRun shouldBe TaskRun(outcome = "Retry", attempts = 3, state = state)
      }
    }

    "run the handler once when the task path allows no retry" in {
      val fixture = new Fixture
      doReturn(busy, priced).when(fixture.handler).handle(input)

      fixture.run(maxRetries = 0).map { taskRun =>
        verify(fixture.handler, times(1)).handle(input)
        taskRun shouldBe TaskRun(outcome = "Retry", attempts = 1, state = state)
      }
    }

    "fail when the handler throws" in {
      val fixture = new Fixture
      doThrow(new IllegalStateException("the price table is gone")).when(fixture.handler).handle(input)

      recoverToExceptionIf[IllegalStateException](fixture.run(maxRetries = 1))
        .map(_.getMessage shouldBe "the price table is gone")
    }

    "fail when the Future of the handler fails" in {
      val fixture = new Fixture
      doReturn(Future.failed(new IllegalStateException("the price service is down")))
        .when(fixture.handler)
        .handle(input)

      recoverToExceptionIf[IllegalStateException](fixture.run(maxRetries = 1))
        .map(_.getMessage shouldBe "the price service is down")
    }
  }
}

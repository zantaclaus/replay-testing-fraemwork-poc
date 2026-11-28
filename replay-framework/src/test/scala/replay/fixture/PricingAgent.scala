package replay.fixture

import com.google.inject.AbstractModule
import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec
import replay.engine.TaskHandler
import replay.engine.TaskInputMapper
import replay.engine.TaskOutcome
import replay.engine.TaskOutputMapper
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

// A very small agent for the framework's own specs: it prices order lines through one downstream client.
// It lives in the test sources, so the framework can be tested end to end without any real agent.

final case class OrderLine(
    workItemId: Long,
    sku: String,
    units: Int,
    total: Option[Int],
    status: String
)

object OrderLine {
  val New = "NEW"
  val Priced = "PRICED"
  val Rejected = "REJECTED"

  implicit val codec: Codec[OrderLine] = deriveCodec
}

final case class OrderState(lines: Vector[OrderLine])

final case class Quote(unitPrice: Int)

object Quote {
  implicit val codec: Codec[Quote] = deriveCodec
}

final case class PricingInput(lines: Vector[OrderLine])

final case class PricedLine(
    workItemId: Long,
    total: Option[Int],
    status: String
)

final case class PricingOutput(lines: Vector[PricedLine])

trait PriceClient {
  def quote(sku: String): Future[Either[String, Quote]]
}

// The production client. Replay must never reach it: if it did, the run would fail loudly.
@Singleton
class HttpPriceClient @Inject() () extends PriceClient {
  override def quote(sku: String): Future[Either[String, Quote]] =
    Future.failed(new IllegalStateException("the real price service is not available in a spec"))
}

@Singleton
class PricingInputMapper @Inject() () extends TaskInputMapper[OrderState, PricingInput] {
  override def toInput(state: OrderState): PricingInput = PricingInput(state.lines)
}

@Singleton
class PricingHandler @Inject() (priceClient: PriceClient)(implicit executionContext: ExecutionContext)
    extends TaskHandler[Future, PricingInput, PricingOutput] {

  // One line after the other, so that the calls happen in the order of the lines.
  override def handle(input: PricingInput): Future[(TaskOutcome, Option[PricingOutput])] =
    input.lines
      .foldLeft(Future.successful(Vector.empty[PricedLine])) { (priced, line) =>
        priced.flatMap(done => price(line).map(done :+ _))
      }
      .map(lines => TaskOutcome.Proceed("priced") -> Some(PricingOutput(lines)))

  private def price(line: OrderLine): Future[PricedLine] =
    priceClient.quote(line.sku).map {
      case Right(quote) =>
        PricedLine(workItemId = line.workItemId, total = Some(quote.unitPrice * line.units), status = OrderLine.Priced)
      case Left(_) => PricedLine(workItemId = line.workItemId, total = None, status = OrderLine.Rejected)
    }
}

@Singleton
class PricingOutputMapper @Inject() () extends TaskOutputMapper[OrderState, PricingOutput] {

  override def applyOutput(state: OrderState, output: PricingOutput): OrderState = {
    val priced = output.lines.map(line => line.workItemId -> line).toMap
    OrderState(state.lines.map { line =>
      priced.get(line.workItemId).fold(line)(result => line.copy(total = result.total, status = result.status))
    })
  }
}

// The production wiring of the fixture agent. Replay uses it as it is and replaces only the price client.
final class PricingAgentModule extends AbstractModule {

  override def configure(): Unit = {
    bind(classOf[PriceClient]).to(classOf[HttpPriceClient])
    bind(classOf[ExecutionContext]).toInstance(ExecutionContext.global)
  }
}

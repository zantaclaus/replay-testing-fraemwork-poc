package replay.fixture

import com.google.inject.Inject
import com.google.inject.Module
import com.typesafe.config.Config
import com.typesafe.config.ConfigFactory
import io.circe.Json
import io.circe.syntax.EncoderOps
import replay.adapter.BoundaryFake
import replay.adapter.CoverageScope
import replay.adapter.DataConfig
import replay.adapter.ReplayAdapter
import replay.adapter.RequestContext
import replay.adapter.StateCodec
import replay.adapter.TaskPath
import replay.model.RecordedRun
import replay.recording.CurrentRecording
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

class FakePriceClient @Inject() (currentRecording: CurrentRecording)(implicit executionContext: ExecutionContext)
    extends PriceClient {

  override def quote(sku: String): Future[Either[String, Quote]] =
    currentRecording
      .answerAs[Quote](
        dependency = FixtureAdapter.PriceDependency,
        method = FixtureAdapter.QuoteMethod,
        request = Json.obj("sku" -> sku.asJson)
      )
      .map(_.left.map(_.message))
}

// Plugs the fixture agent into the framework, the way an agent team plugs in a real one.
// It is registered in src/test/resources/META-INF/services under the name "fixture".
final class FixtureAdapter extends ReplayAdapter {
  override type State = OrderState

  override def name: String = FixtureAdapter.Name

  override def dataConfig: DataConfig = DataConfig(
    agentName = FixtureAdapter.AgentName,
    selectingStateIds = Set(FixtureAdapter.SelectingState),
    knownStateIds = Set(FixtureAdapter.SelectingState, FixtureAdapter.NextState),
    dependencyAgentName = FixtureAdapter.AgentName,
    needsSubjectId = false
  )

  override def productionModule: Module = new PricingAgentModule

  override def taskPath: TaskPath = TaskPath(
    inputMapper = classOf[PricingInputMapper],
    handler = classOf[PricingHandler],
    outputMapper = classOf[PricingOutputMapper],
    inputType = classOf[PricingInput],
    outputType = classOf[PricingOutput],
    maxRetries = 1
  )

  override def stateCodec: StateCodec[OrderState] = new StateCodec[OrderState] {
    override def decode(run: RecordedRun): Either[String, OrderState] =
      run.items.foldLeft[Either[String, Vector[OrderLine]]](Right(Vector.empty)) { (decoded, item) =>
        for {
          lines <- decoded
          input <- item.input.toRight(s"work item ${item.workItemId} has no input state")
          line <- input.as[OrderLine].left.map(problem => s"input state cannot be read: ${problem.message}")
        } yield lines :+ line
      }.map(OrderState(_))

    override def encode(state: OrderState): Map[Long, Json] =
      state.lines.map(line => line.workItemId -> line.asJson).toMap
  }

  override def requestContext(run: RecordedRun): RequestContext =
    RequestContext(runId = run.runId, tenantId = run.tenantId, subjectId = run.subjectId, attributes = Map.empty)

  override def boundaryFakes: Seq[BoundaryFake] =
    Seq(BoundaryFake.of(boundary = classOf[PriceClient], fake = classOf[FakePriceClient]))

  override def coverageScope: CoverageScope = CoverageScope(
    packages = Seq.empty,
    helperClasses = Seq(
      "replay.fixture.PricingInputMapper",
      "replay.fixture.PricingHandler",
      "replay.fixture.PricingOutputMapper"
    )
  )

  // The fixture agent's source is in the test sources of this module.
  override def fixedSettings: Config = ConfigFactory.parseString("""replay.coverage.sourceRoots = "src/test/scala"""")

  override def reportAllowlist: Seq[String] = Seq("state:/status", "state:/total")
}

object FixtureAdapter {
  val Name = "fixture"
  val AgentName = "fixture-agent"
  val SelectingState = 10
  val NextState = 11
  val PriceDependency = "price"
  val QuoteMethod = "quote"
}

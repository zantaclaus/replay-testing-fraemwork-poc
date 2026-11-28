package sample.agent.replay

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
import replay.model.CallName
import replay.model.CallOrderMark
import replay.model.ComparisonRule
import replay.model.RecordedRun
import replay.model.RuleKind
import replay.model.RuleStatus
import sample.agent.client.CatalogClient
import sample.agent.client.NotifierClient
import sample.agent.client.QuotaClient
import sample.agent.model.AllocationInput
import sample.agent.model.AllocationOutput
import sample.agent.model.TaskState
import sample.agent.model.WorkItemState
import sample.agent.task.AllocationHandler
import sample.agent.task.AllocationInputMapper
import sample.agent.task.AllocationOutputMapper
import sample.agent.wiring.SampleAgentModule

// Everything the sample agent tells the replay framework about itself. This is the whole integration.
final class SampleReplayAdapter extends ReplayAdapter {
  override type State = TaskState

  override def name: String = SampleReplayAdapter.Name

  override def dataConfig: DataConfig = DataConfig(
    agentName = "sample-agent",
    selectingStateIds = Set(20),
    knownStateIds = Set(20, 21),
    dependencyAgentName = "SAMPLE-AGENT",
    needsSubjectId = true
  )

  override def productionModule: Module = new SampleAgentModule

  override def taskPath: TaskPath = TaskPath(
    inputMapper = classOf[AllocationInputMapper],
    handler = classOf[AllocationHandler],
    outputMapper = classOf[AllocationOutputMapper],
    inputType = classOf[AllocationInput],
    outputType = classOf[AllocationOutput],
    maxRetries = SampleReplayAdapter.MaxRetries
  )

  override def stateCodec: StateCodec[TaskState] = new StateCodec[TaskState] {
    override def decode(run: RecordedRun): Either[String, TaskState] =
      run.items.foldLeft[Either[String, Vector[WorkItemState]]](Right(Vector.empty)) { (decoded, item) =>
        for {
          items <- decoded
          input <- item.input.toRight(s"work item ${item.workItemId} has no input state")
          state <- input.as[WorkItemState].left.map(problem => s"input state cannot be read: ${problem.message}")
        } yield items :+ state
      }.map(TaskState(_))

    override def encode(state: TaskState): Map[Long, Json] =
      state.items.map(item => item.workItemId -> item.asJson).toMap
  }

  override def requestContext(run: RecordedRun): RequestContext =
    RequestContext(runId = run.runId, tenantId = run.tenantId, subjectId = run.subjectId, attributes = Map.empty)

  override def boundaryFakes: Seq[BoundaryFake] = Seq(
    BoundaryFake.of(boundary = classOf[CatalogClient], fake = classOf[FakeCatalogClient]),
    BoundaryFake.of(boundary = classOf[QuotaClient], fake = classOf[FakeQuotaClient]),
    BoundaryFake.of(boundary = classOf[NotifierClient], fake = classOf[FakeNotifierClient])
  )

  override def coverageScope: CoverageScope =
    CoverageScope(packages = Seq("sample.agent.task"), helperClasses = Seq("sample.agent.pricing.PriceCalculator"))

  override def comparisonRules: Seq[ComparisonRule] = Seq(
    ComparisonRule(
      id = "updated-at",
      pattern = "state:/updatedAt",
      kind = RuleKind.Ignore,
      reason = "Stamped with the time of the run",
      status = RuleStatus.Approved
    ),
    ComparisonRule(
      id = "trace-id",
      pattern = "call:quota.reserve:request/traceId",
      kind = RuleKind.Ignore,
      reason = "Generated for every call",
      status = RuleStatus.Approved
    ),
    ComparisonRule(
      id = "total-rounding",
      pattern = "state:/allocation/total",
      kind = RuleKind.ExpectedDifference,
      reason = "The new path rounds half up, the legacy agent cut off. Approved change",
      status = RuleStatus.Approved
    ),
    ComparisonRule(
      id = "rejected-history",
      pattern = "state:/history",
      kind = RuleKind.ExpectedDifference,
      reason = "Proposal: stop writing a history entry for rejected items",
      status = RuleStatus.Proposed
    ),
    ComparisonRule(
      id = "account-ref",
      pattern = "call:notifier.notify:request/accountRef",
      kind = RuleKind.MaskedValue,
      reason = "Masked at the source",
      status = RuleStatus.Approved
    )
  )

  override def callOrderMarks: Seq[CallOrderMark] = Seq(
    CallOrderMark(
      first = CallName(dependency = "quota", method = "reserve"),
      second = CallName(dependency = "notifier", method = "notify")
    )
  )

  override def fixedSettings: Config = ConfigFactory.parseString("""replay.productionZone = "UTC"""")

  override def outOfScope(run: RecordedRun): Option[String] =
    if (run.tenantId == SampleReplayAdapter.TestTenant) Some(s"test tenant ${SampleReplayAdapter.TestTenant}") else None

  override def reportAllowlist: Seq[String] =
    Seq(
      "state:/status",
      "state:/attempts",
      "state:/allocation/total",
      "state:/allocation/units",
      "call:quota.reserve:request/units"
    )
}

object SampleReplayAdapter {
  val Name = "sample"
  val MaxRetries = 1
  val TestTenant = 999
}

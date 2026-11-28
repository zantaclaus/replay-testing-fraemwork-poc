package replay.adapter

import com.google.inject.Module
import com.typesafe.config.Config
import com.typesafe.config.ConfigFactory
import io.circe.Json
import replay.model.CallOrderMark
import replay.model.ComparisonRule
import replay.model.NoPrint
import replay.model.RecordedRun

// How the recorded tables spell this agent, and which state ids belong to it.
final case class DataConfig(
    agentName: String,
    selectingStateIds: Set[Int],
    knownStateIds: Set[Int],
    dependencyAgentName: String,
    needsSubjectId: Boolean
)

// The classes of the new path, and how the engine runs them. Only EngineWiring looks inside.
final case class TaskPath(
    inputMapper: Class[_],
    handler: Class[_],
    outputMapper: Class[_],
    inputType: Class[_],
    outputType: Class[_],
    maxRetries: Int
)

final case class BoundaryFake(
    boundary: Class[_],
    fake: Class[_]
)

object BoundaryFake {
  def of[T](boundary: Class[T], fake: Class[_ <: T]): BoundaryFake = BoundaryFake(boundary = boundary, fake = fake)
}

final case class CoverageScope(
    packages: Seq[String],
    helperClasses: Seq[String]
)

final case class RequestContext(
    runId: String,
    tenantId: Int,
    subjectId: Option[NoPrint[Long]],
    attributes: Map[String, String]
)

trait StateCodec[S] {
  // Builds the engine state from the recorded INPUT rows.
  def decode(run: RecordedRun): Either[String, S]

  // One JSON state per work item id. It is compared with the recorded OUTPUT rows.
  def encode(state: S): Map[Long, Json]
}

// Everything a new agent provides. Register it in META-INF/services/replay.adapter.ReplayAdapter (one line).
trait ReplayAdapter {
  type State

  def name: String
  def dataConfig: DataConfig
  def productionModule: Module
  def taskPath: TaskPath
  def stateCodec: StateCodec[State]
  def requestContext(run: RecordedRun): RequestContext
  def boundaryFakes: Seq[BoundaryFake]
  def coverageScope: CoverageScope

  def comparisonRules: Seq[ComparisonRule] = Seq.empty
  def callOrderMarks: Seq[CallOrderMark] = Seq.empty
  def fixedSettings: Config = ConfigFactory.empty()
  def outOfScope(run: RecordedRun): Option[String] = None

  // S2: only values at these paths may appear in a report. Same pattern syntax as comparison rules.
  def reportAllowlist: Seq[String] = Seq.empty
}

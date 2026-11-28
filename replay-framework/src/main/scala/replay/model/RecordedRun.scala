package replay.model

import io.circe.Json
import java.time.Instant

final case class CallName(
    dependency: String,
    method: String
) {
  def label: String = s"$dependency.$method"
}

final case class RecordedCall(
    dependency: String,
    method: String,
    createdAt: Instant,
    request: Json,
    response: Option[Json],
    error: Option[String]
) {
  def name: CallName = CallName(dependency = dependency, method = method)
}

final case class WorkItemRecord(
    workItemId: Long,
    stateId: Int,
    createdAt: Instant,
    input: Option[Json],
    output: Option[Json]
)

// Everything production recorded about one task run of the legacy agent.
final case class RecordedRun(
    runId: String,
    hour: HourId,
    tenantId: Int,
    subjectId: Option[NoPrint[Long]],
    items: Vector[WorkItemRecord],
    calls: Vector[RecordedCall]
)

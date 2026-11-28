package sample.agent.model

import io.circe.Codec
import io.circe.Json
import io.circe.generic.semiauto.deriveCodec

final case class Allocation(
    units: Int,
    unitPrice: BigDecimal,
    total: BigDecimal,
    reservationId: String
)

final case class HistoryEntry(
    event: String,
    detail: String
)

// The state of one work item, as the workflow engine stores it.
final case class WorkItemState(
    workItemId: Long,
    tenantId: Int,
    itemCode: String,
    requestedUnits: Int,
    status: String,
    attempts: Int,
    allocation: Option[Allocation],
    history: Vector[HistoryEntry],
    updatedAt: String,
    ballast: Json
)

object WorkItemState {
  val Pending = "PENDING"
  val Allocated = "ALLOCATED"
  val Rejected = "REJECTED"
  val Waiting = "WAITING"

  implicit val allocationCodec: Codec[Allocation] = deriveCodec
  implicit val historyCodec: Codec[HistoryEntry] = deriveCodec
  implicit val codec: Codec[WorkItemState] = deriveCodec
}

// The engine state of one task run: one or more work items.
final case class TaskState(items: Vector[WorkItemState])

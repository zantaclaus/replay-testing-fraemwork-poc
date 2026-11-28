package sample.agent.model

final case class ItemRequest(
    workItemId: Long,
    tenantId: Int,
    itemCode: String,
    requestedUnits: Int
)

final case class AllocationInput(items: Vector[ItemRequest])

final case class ItemDecision(
    workItemId: Long,
    status: String,
    allocation: Option[Allocation],
    event: Option[HistoryEntry]
)

final case class AllocationOutput(
    decisions: Vector[ItemDecision],
    decidedAt: String
)

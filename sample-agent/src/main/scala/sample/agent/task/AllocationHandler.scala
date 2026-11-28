package sample.agent.task

import com.google.inject.Inject
import com.google.inject.Singleton
import java.time.Clock
import java.util.UUID
import replay.engine.TaskHandler
import replay.engine.TaskOutcome
import sample.agent.client.CatalogClient
import sample.agent.client.NotifierClient
import sample.agent.client.QuotaClient
import sample.agent.model.Allocation
import sample.agent.model.AllocationInput
import sample.agent.model.AllocationOutput
import sample.agent.model.CatalogEntry
import sample.agent.model.HistoryEntry
import sample.agent.model.ItemDecision
import sample.agent.model.ItemRequest
import sample.agent.model.Notice
import sample.agent.model.ReserveRequest
import sample.agent.model.WorkItemState
import sample.agent.pricing.PriceCalculator
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.concurrent.Promise

// The new task-handler path of the sample agent. It allocates units for every work item of a run:
// look the item up in the catalog, reserve quota, and tell the notifier once per run.
//
// It carries five planted defects, so that a replay has something to find. Each is marked "Planted".
@Singleton
class AllocationHandler @Inject() (
    catalogClient: CatalogClient,
    quotaClient: QuotaClient,
    notifierClient: NotifierClient,
    priceCalculator: PriceCalculator,
    clock: Clock
)(implicit executionContext: ExecutionContext)
    extends TaskHandler[Future, AllocationInput, AllocationOutput] {

  private val BulkUnits = 500
  private val StuckUnits = 7777

  override def handle(input: AllocationInput): Future[(TaskOutcome, Option[AllocationOutput])] =
    decideAll(input.items).flatMap { decisions =>
      val output = AllocationOutput(decisions = decisions, decidedAt = clock.instant().toString)
      val allocated = decisions.count(_.status == WorkItemState.Allocated)
      if (decisions.exists(_.status == WorkItemState.Waiting))
        Future.successful(TaskOutcome.Retry("quota is busy") -> Some(output))
      // Planted: the legacy agent also notified when nothing was allocated.
      else if (allocated == 0) Future.successful(TaskOutcome.Stop("nothing was allocated") -> Some(output))
      else
        notifierClient
          .notify(
            Notice(
              tenantId = input.items.head.tenantId,
              accountRef = s"acct-${input.items.head.tenantId}",
              allocated = allocated,
              rejected = decisions.size - allocated
            )
          )
          .map(_ => TaskOutcome.Proceed("allocated") -> Some(output))
    }

  // One item after the other, because the quota service counts reservations in order.
  private def decideAll(items: Vector[ItemRequest]): Future[Vector[ItemDecision]] =
    items.foldLeft(Future.successful(Vector.empty[ItemDecision])) { (decided, item) =>
      decided.flatMap(decisions => decide(item).map(decisions :+ _))
    }

  private def decide(item: ItemRequest): Future[ItemDecision] =
    catalogClient.describe(item.itemCode).flatMap {
      case Left(_) => Future.successful(waiting(item))
      case Right(entry) =>
        // Planted: the legacy agent rejected negative units. The new path fails.
        require(item.requestedUnits >= 0, "requested units must not be negative")
        if (item.requestedUnits == StuckUnits)
          // Planted: waits for a signal that never comes.
          Promise[ItemDecision]().future
        else if (item.requestedUnits > BulkUnits)
          // Planted: a stock check that the legacy agent never made.
          catalogClient.checkStock(item.itemCode).flatMap(_ => reserve(item = item, entry = entry))
        else if (entry.active) reserve(item = item, entry = entry)
        // Planted: the legacy agent wrote a history entry for a rejected item.
        else Future.successful(ItemDecision(
          workItemId = item.workItemId,
          status = WorkItemState.Rejected,
          allocation = None,
          event = None
        ))
    }

  private def reserve(item: ItemRequest, entry: CatalogEntry): Future[ItemDecision] = {
    val units = math.min(item.requestedUnits, entry.maxUnits)
    val request = ReserveRequest(
      tenantId = item.tenantId,
      itemCode = item.itemCode,
      units = units,
      traceId = UUID.randomUUID().toString
    )
    quotaClient.reserve(request).map {
      case Left(_) => waiting(item)
      case Right(reservation) =>
        ItemDecision(
          workItemId = item.workItemId,
          status = WorkItemState.Allocated,
          allocation = Some(
            Allocation(
              units = reservation.grantedUnits,
              unitPrice = entry.unitPrice,
              total = priceCalculator.total(unitPrice = entry.unitPrice, units = reservation.grantedUnits),
              reservationId = reservation.reservationId
            )
          ),
          event = Some(HistoryEntry(event = "allocated", detail = s"${reservation.grantedUnits} units"))
        )
    }
  }

  private def waiting(item: ItemRequest): ItemDecision =
    ItemDecision(workItemId = item.workItemId, status = WorkItemState.Waiting, allocation = None, event = None)
}

package sample.agent.replay.synthetic

import io.circe.Json
import io.circe.syntax.EncoderOps
import java.util.SplittableRandom
import sample.agent.model.Allocation
import sample.agent.model.CatalogEntry
import sample.agent.model.ClientModels._
import sample.agent.model.HistoryEntry
import sample.agent.model.Notice
import sample.agent.model.NoticeReceipt
import sample.agent.model.Reservation
import sample.agent.model.ReserveRequest
import sample.agent.model.WorkItemState
import scala.math.BigDecimal.RoundingMode

final case class LegacyCall(
    dependency: String,
    method: String,
    request: Json,
    response: Option[Json],
    error: Option[String]
)

final case class LegacyResult(
    outputs: Vector[WorkItemState],
    calls: Vector[LegacyCall]
)

// The downstream services as the legacy agent saw them. A catalog entry depends only on the item code,
// so the same item always has the same price.
final class LegacyWorld(random: SplittableRandom) {
  private val BusyPercent = 2

  def catalog(itemCode: String): CatalogEntry = {
    val hash = itemCode.hashCode & 0x7fffffff
    val cents = 100 + hash % 9900
    val halfCent = if (hash % 50 == 0) BigDecimal("0.005") else BigDecimal(0)
    CatalogEntry(
      unitPrice = BigDecimal(cents) / 100 + halfCent,
      maxUnits = 50 + (hash / 7) % 950,
      active = hash % 200 != 0
    )
  }

  def quotaIsBusy(): Boolean = random.nextInt(100) < BusyPercent

  def nextId(prefix: String): String = s"$prefix-${java.lang.Long.toHexString(random.nextLong() & 0xffffffffffL)}"
}

// Plays legacy agent A: what it wrote and what it called for one run. It is written on its own, not shared with
// the new path, because the point of replay is to compare two implementations.
object LegacyAgent {
  val MaskedAccount = "***"

  def run(items: Vector[WorkItemState], world: LegacyWorld, finishedAt: String, maxRetries: Int): LegacyResult = {
    def attempt(number: Int, earlierCalls: Vector[LegacyCall]): LegacyResult = {
      val (outputs, calls) = items.foldLeft((Vector.empty[WorkItemState], earlierCalls)) { case ((done, made), item) =>
        val (output, itemCalls) = decide(item = item, world = world, finishedAt = finishedAt)
        (done :+ output, made ++ itemCalls)
      }
      val waiting = outputs.exists(_.status == WorkItemState.Waiting)
      if (waiting && number <= maxRetries) attempt(number = number + 1, earlierCalls = calls)
      else if (waiting) LegacyResult(outputs = outputs, calls = calls)
      else LegacyResult(outputs = outputs, calls = calls :+ notify(outputs))
    }
    attempt(number = 1, earlierCalls = Vector.empty)
  }

  private def decide(
      item: WorkItemState,
      world: LegacyWorld,
      finishedAt: String
  ): (WorkItemState, Vector[LegacyCall]) = {
    val entry = world.catalog(item.itemCode)
    val described = LegacyCall(
      dependency = "catalog",
      method = "describe",
      request = Json.obj("itemCode" -> item.itemCode.asJson),
      response = Some(entry.asJson),
      error = None
    )
    if (item.requestedUnits < 0)
      rejected(item = item, detail = "invalid units", finishedAt = finishedAt) -> Vector(described)
    else if (entry.active) {
      val units = math.min(item.requestedUnits, entry.maxUnits)
      val request = ReserveRequest(
        tenantId = item.tenantId,
        itemCode = item.itemCode,
        units = units,
        traceId = world.nextId("legacy")
      )
      if (world.quotaIsBusy()) {
        val busy = LegacyCall(
          dependency = "quota",
          method = "reserve",
          request = request.asJson,
          response = None,
          error = Some("quota busy")
        )
        item.copy(status = WorkItemState.Waiting, attempts = item.attempts + 1, updatedAt = finishedAt) -> Vector(
          described,
          busy
        )
      } else {
        val reservation = Reservation(reservationId = world.nextId("res"), grantedUnits = units)
        val reserved = LegacyCall(
          dependency = "quota",
          method = "reserve",
          request = request.asJson,
          response = Some(reservation.asJson),
          error = None
        )
        val allocation = Allocation(
          units = units,
          unitPrice = entry.unitPrice,
          total = (entry.unitPrice * units).setScale(2, RoundingMode.DOWN),
          reservationId = reservation.reservationId
        )
        item.copy(
          status = WorkItemState.Allocated,
          allocation = Some(allocation),
          history = item.history :+ HistoryEntry(event = "allocated", detail = s"$units units"),
          updatedAt = finishedAt
        ) -> Vector(described, reserved)
      }
    } else rejected(item = item, detail = "inactive item", finishedAt = finishedAt) -> Vector(described)
  }

  private def rejected(item: WorkItemState, detail: String, finishedAt: String): WorkItemState =
    item.copy(
      status = WorkItemState.Rejected,
      history = item.history :+ HistoryEntry(event = "rejected", detail = detail),
      updatedAt = finishedAt
    )

  // The warehouse masks the account reference at the source.
  private def notify(outputs: Vector[WorkItemState]): LegacyCall = {
    val allocated = outputs.count(_.status == WorkItemState.Allocated)
    val notice = Notice(
      tenantId = outputs.head.tenantId,
      accountRef = MaskedAccount,
      allocated = allocated,
      rejected = outputs.size - allocated
    )
    LegacyCall(
      dependency = "notifier",
      method = "notify",
      request = notice.asJson,
      response = Some(NoticeReceipt(accepted = true).asJson),
      error = None
    )
  }
}

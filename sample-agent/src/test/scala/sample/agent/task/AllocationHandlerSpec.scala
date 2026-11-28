package sample.agent.task

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AsyncWordSpec
import replay.engine.TaskOutcome
import sample.agent.client.CatalogClient
import sample.agent.client.NotifierClient
import sample.agent.client.QuotaClient
import sample.agent.model.Allocation
import sample.agent.model.AllocationInput
import sample.agent.model.AllocationOutput
import sample.agent.model.CatalogEntry
import sample.agent.model.ClientError
import sample.agent.model.HistoryEntry
import sample.agent.model.ItemDecision
import sample.agent.model.ItemRequest
import sample.agent.model.Notice
import sample.agent.model.NoticeReceipt
import sample.agent.model.Reservation
import sample.agent.model.ReserveRequest
import sample.agent.pricing.PriceCalculator
import scala.concurrent.Future

class AllocationHandlerSpec extends AsyncWordSpec with Matchers {

  private val now = Instant.parse("2026-11-28T10:00:00Z")
  private val item = ItemRequest(workItemId = 1L, tenantId = 7, itemCode = "IT-0001", requestedUnits = 3)

  private final class Fixture {
    val catalog: CatalogClient = mock(classOf[CatalogClient])
    val quota: QuotaClient = mock(classOf[QuotaClient])
    val notifier: NotifierClient = mock(classOf[NotifierClient])
    val handler = new AllocationHandler(catalog, quota, notifier, new PriceCalculator, Clock.fixed(now, ZoneOffset.UTC))
  }

  "AllocationHandler" should {
    "allocate, round the total half up, and notify once" in {
      val fixture = new Fixture
      doReturn(Future.successful(Right(CatalogEntry(unitPrice = BigDecimal("3.335"), maxUnits = 10, active = true))))
        .when(fixture.catalog)
        .describe("IT-0001")
      doReturn(Future.successful(Right(Reservation(reservationId = "res-1", grantedUnits = 3)))).when(fixture.quota)
        .reserve(any())
      doReturn(Future.successful(Right(NoticeReceipt(accepted = true)))).when(fixture.notifier).notify(any())

      fixture.handler.handle(AllocationInput(Vector(item))).map { result =>
        val reserved = ArgumentCaptor.forClass(classOf[ReserveRequest])
        verify(fixture.quota).reserve(reserved.capture())
        reserved.getValue.copy(traceId = "") shouldBe ReserveRequest(
          tenantId = 7,
          itemCode = "IT-0001",
          units = 3,
          traceId = ""
        )
        verify(fixture.notifier).notify(Notice(tenantId = 7, accountRef = "acct-7", allocated = 1, rejected = 0))

        result shouldBe (TaskOutcome.Proceed("allocated") -> Some(
          AllocationOutput(
            decisions = Vector(
              ItemDecision(
                workItemId = 1L,
                status = "ALLOCATED",
                allocation = Some(Allocation(
                  units = 3,
                  unitPrice = BigDecimal("3.335"),
                  total = BigDecimal("10.01"),
                  reservationId = "res-1"
                )),
                event = Some(HistoryEntry(event = "allocated", detail = "3 units"))
              )
            ),
            decidedAt = "2026-11-28T10:00:00Z"
          )
        ))
      }
    }

    "ask for a retry and not notify when the quota service is busy" in {
      val fixture = new Fixture
      doReturn(Future.successful(Right(CatalogEntry(unitPrice = BigDecimal("2.00"), maxUnits = 10, active = true))))
        .when(fixture.catalog)
        .describe("IT-0001")
      doReturn(Future.successful(Left(ClientError("quota busy")))).when(fixture.quota).reserve(any())

      fixture.handler.handle(AllocationInput(Vector(item))).map { result =>
        verify(fixture.notifier, never()).notify(any())
        result shouldBe (TaskOutcome.Retry("quota is busy") -> Some(
          AllocationOutput(
            decisions = Vector(ItemDecision(workItemId = 1L, status = "WAITING", allocation = None, event = None)),
            decidedAt = "2026-11-28T10:00:00Z"
          )
        ))
      }
    }

    "fail on negative units" in {
      val fixture = new Fixture
      doReturn(Future.successful(Right(CatalogEntry(unitPrice = BigDecimal("2.00"), maxUnits = 10, active = true))))
        .when(fixture.catalog)
        .describe("IT-0001")

      recoverToExceptionIf[IllegalArgumentException] {
        fixture.handler.handle(AllocationInput(Vector(item.copy(requestedUnits = -1))))
      }.map(error => error.getMessage shouldBe "requirement failed: requested units must not be negative")
    }
  }
}

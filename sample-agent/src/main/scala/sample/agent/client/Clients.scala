package sample.agent.client

import com.google.inject.Inject
import com.google.inject.Singleton
import sample.agent.model.CatalogEntry
import sample.agent.model.ClientError
import sample.agent.model.Notice
import sample.agent.model.NoticeReceipt
import sample.agent.model.Reservation
import sample.agent.model.ReserveRequest
import sample.agent.model.StockLevel
import scala.concurrent.Future

// The three downstream services of the sample agent. These interfaces are the boundaries that replay fakes.

trait CatalogClient {
  def describe(itemCode: String): Future[Either[ClientError, CatalogEntry]]
  def checkStock(itemCode: String): Future[Either[ClientError, StockLevel]]
}

trait QuotaClient {
  def reserve(request: ReserveRequest): Future[Either[ClientError, Reservation]]
}

trait NotifierClient {
  def notify(notice: Notice): Future[Either[ClientError, NoticeReceipt]]
}

// The production clients would call real services. In this sample they only fail, loudly:
// if replay ever reached one of them, the run would not pass unnoticed.

@Singleton
class HttpCatalogClient @Inject() () extends CatalogClient {
  override def describe(itemCode: String): Future[Either[ClientError, CatalogEntry]] =
    RealService.unreachable("catalog")
  override def checkStock(itemCode: String): Future[Either[ClientError, StockLevel]] =
    RealService.unreachable("catalog")
}

@Singleton
class HttpQuotaClient @Inject() () extends QuotaClient {
  override def reserve(request: ReserveRequest): Future[Either[ClientError, Reservation]] =
    RealService.unreachable("quota")
}

@Singleton
class HttpNotifierClient @Inject() () extends NotifierClient {
  override def notify(notice: Notice): Future[Either[ClientError, NoticeReceipt]] = RealService.unreachable("notifier")
}

private object RealService {
  def unreachable[A](service: String): Future[A] =
    Future.failed(new IllegalStateException(s"the real $service service is not available in the sample"))
}

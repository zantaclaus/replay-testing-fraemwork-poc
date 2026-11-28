package sample.agent.replay

import com.google.inject.Inject
import io.circe.Json
import io.circe.syntax.EncoderOps
import replay.recording.CurrentRecording
import sample.agent.client.CatalogClient
import sample.agent.client.NotifierClient
import sample.agent.client.QuotaClient
import sample.agent.model.CatalogEntry
import sample.agent.model.ClientError
import sample.agent.model.ClientModels._
import sample.agent.model.Notice
import sample.agent.model.NoticeReceipt
import sample.agent.model.Reservation
import sample.agent.model.ReserveRequest
import sample.agent.model.StockLevel
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

// A fake says how a method call looks in the recording (dependency, method, request JSON).
// The framework finds the recorded answer of the current run, or fails the run if there is none.

class FakeCatalogClient @Inject() (currentRecording: CurrentRecording)(implicit executionContext: ExecutionContext)
    extends CatalogClient {

  override def describe(itemCode: String): Future[Either[ClientError, CatalogEntry]] =
    currentRecording
      .answerAs[CatalogEntry](
        dependency = "catalog",
        method = "describe",
        request = Json.obj("itemCode" -> itemCode.asJson)
      )
      .map(_.left.map(error => ClientError(error.message)))

  override def checkStock(itemCode: String): Future[Either[ClientError, StockLevel]] =
    currentRecording
      .answerAs[StockLevel](
        dependency = "catalog",
        method = "checkStock",
        request = Json.obj("itemCode" -> itemCode.asJson)
      )
      .map(_.left.map(error => ClientError(error.message)))
}

class FakeQuotaClient @Inject() (currentRecording: CurrentRecording)(implicit executionContext: ExecutionContext)
    extends QuotaClient {

  override def reserve(request: ReserveRequest): Future[Either[ClientError, Reservation]] =
    currentRecording
      .answerAs[Reservation](dependency = "quota", method = "reserve", request = request.asJson)
      .map(_.left.map(error => ClientError(error.message)))
}

class FakeNotifierClient @Inject() (currentRecording: CurrentRecording)(implicit executionContext: ExecutionContext)
    extends NotifierClient {

  override def notify(notice: Notice): Future[Either[ClientError, NoticeReceipt]] =
    currentRecording
      .answerAs[NoticeReceipt](dependency = "notifier", method = "notify", request = notice.asJson)
      .map(_.left.map(error => ClientError(error.message)))
}

package sample.agent.model

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec

final case class ClientError(message: String)

final case class CatalogEntry(
    unitPrice: BigDecimal,
    maxUnits: Int,
    active: Boolean
)

final case class StockLevel(available: Int)

final case class ReserveRequest(
    tenantId: Int,
    itemCode: String,
    units: Int,
    traceId: String
)

final case class Reservation(
    reservationId: String,
    grantedUnits: Int
)

final case class Notice(
    tenantId: Int,
    accountRef: String,
    allocated: Int,
    rejected: Int
)

final case class NoticeReceipt(accepted: Boolean)

object ClientModels {
  implicit val catalogEntryCodec: Codec[CatalogEntry] = deriveCodec
  implicit val stockLevelCodec: Codec[StockLevel] = deriveCodec
  implicit val reserveRequestCodec: Codec[ReserveRequest] = deriveCodec
  implicit val reservationCodec: Codec[Reservation] = deriveCodec
  implicit val noticeCodec: Codec[Notice] = deriveCodec
  implicit val noticeReceiptCodec: Codec[NoticeReceipt] = deriveCodec
}

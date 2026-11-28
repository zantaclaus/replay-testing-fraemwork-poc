package replay.recording

import io.circe.literal.JsonStringContext
import java.time.Instant
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.CallName
import replay.model.RecordedCall

class CallLedgerSpec extends AnyWordSpec with Matchers {

  private val reserve = CallName(dependency = "quota", method = "reserve")
  private val refund = CallName(dependency = "quota", method = "refund")

  private val reserved = RecordedCall(
    dependency = "quota",
    method = "reserve",
    createdAt = Instant.EPOCH,
    request = json"""{"units": 5}""",
    response = Some(json"""{"granted": 5}"""),
    error = None
  )

  private def ledger(sequence: Vector[CallName]): CallLedger =
    CallLedger(
      changed = Vector(ChangedCall(recorded = reserved, request = json"""{"units": 6}""")),
      missing = Vector(reserved.copy(method = "release")),
      unrecorded = Vector(refund),
      sequence = sequence
    )

  "CallLedger" should {
    "be empty when nothing was called and no recorded call is left over" in {
      CallLedger.empty shouldBe CallLedger(
        changed = Vector.empty,
        missing = Vector.empty,
        unrecorded = Vector.empty,
        sequence = Vector.empty
      )
    }

    "equal another ledger of the same calls, so one run can be compared with another" in {
      ledger(Vector(reserve, refund)) shouldBe ledger(Vector(reserve, refund))
    }

    "tell two ledgers apart by the order in which the calls were made" in {
      ledger(Vector(reserve, refund)) should not be ledger(Vector(refund, reserve))
    }

    "keep a changed call with the recorded request and the request the new path made" in {
      ledger(Vector(reserve)).changed shouldBe
        Vector(ChangedCall(recorded = reserved, request = json"""{"units": 6}"""))
    }
  }
}

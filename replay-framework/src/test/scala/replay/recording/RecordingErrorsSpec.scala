package replay.recording

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.CallName

class RecordingErrorsSpec extends AnyWordSpec with Matchers {

  private val refund = CallName(dependency = "quota", method = "refund")

  "RecordedError" should {
    "carry the message that the legacy agent got from the dependency" in {
      RecordedError("quota busy").message shouldBe "quota busy"
    }
  }

  "UnrecordedCallException" should {
    "name the call that no recorded call matches" in {
      val error = new UnrecordedCallException(refund)

      error shouldBe a[RuntimeException]
      (error.call, error.getMessage) shouldBe ((refund, "no recorded call matches quota.refund"))
    }
  }

  "RecordingClosedException" should {
    "say that no recorded run is being replayed" in {
      val error = new RecordingClosedException

      error shouldBe a[RuntimeException]
      error.getMessage shouldBe "no recorded run is being replayed"
    }
  }

  "UnreadableAnswerException" should {
    "name the call whose recorded answer cannot be read, and say why" in {
      val error = new UnreadableAnswerException(call = refund, detail = "Missing required field")

      error shouldBe a[RuntimeException]
      (error.call, error.getMessage) shouldBe
        ((refund, "the recorded answer of quota.refund cannot be read: Missing required field"))
    }
  }
}

package replay.model

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class NoPrintSpec extends AnyWordSpec with Matchers {

  "NoPrint" should {
    "never print its value" in {
      val subject = NoPrint(424242L)
      subject.toString shouldBe "<no-print>"
      s"subject=$subject" shouldBe "subject=<no-print>"
    }

    "give the value only when a loader asks for it" in {
      NoPrint(424242L).reveal shouldBe 424242L
    }

    "compare by value" in {
      NoPrint(7L) shouldBe NoPrint(7L)
    }
  }
}

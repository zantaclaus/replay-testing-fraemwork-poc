package replay.progress

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class PanelTerminalSpec extends AnyWordSpec with Matchers {

  private val Frame = "\u001b[1;1Hpulling     4 of 8 hours · 48,485 of 155,622 runs\u001b[K\u001b[2;1H\u001b[J"

  // What reaches a stream while `body` runs. The stream holds back what it gets until it is flushed.
  private def reaching(body: PrintStream => Unit): String = {
    val reached = new ByteArrayOutputStream()
    body(new PrintStream(new BufferedOutputStream(reached, 65536), false, StandardCharsets.UTF_8))
    reached.toString(StandardCharsets.UTF_8)
  }

  "PanelTerminal" should {
    "write a frame to the error stream as it is, and at once" in {
      reaching(stream => Console.withErr(stream)(new PanelTerminal().write(Frame))) shouldBe Frame
    }

    "leave the output stream alone" in {
      reaching { stream =>
        Console.withOut(stream) {
          Console.withErr(new PrintStream(new ByteArrayOutputStream()))(new PanelTerminal().write(Frame))
          Console.out.flush()
        }
      } shouldBe ""
    }
  }
}

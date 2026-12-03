package replay.progress

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class PanelFrameSpec extends AnyWordSpec with Matchers {

  private val frame = new PanelFrame()
  private val Escape = "\u001b["

  "PanelFrame" should {
    "write every line at its own place, clear what an older frame left, and wait under the screen" in {
      frame.draw(Vector("pulling     4 of 8 hours", "", "changes     none yet")) shouldBe
        s"${Escape}1;1Hpulling     4 of 8 hours${Escape}K" +
        s"${Escape}2;1H${Escape}K" +
        s"${Escape}3;1Hchanges     none yet${Escape}K" +
        s"${Escape}4;1H${Escape}J"
    }

    "clear the whole terminal for a screen without lines" in {
      frame.draw(Vector.empty) shouldBe s"${Escape}1;1H${Escape}J"
    }

    "never end a line or change a mode of the terminal" in {
      val drawn = frame.clear + frame.draw(Vector.fill(40)("in flight   2026112716 [#########...........]  48%"))

      drawn should not include "\n"
      drawn should not include "\r"
      // Only three kinds of control sequences are used: go to a place, clear the line, clear the screen.
      drawn.replaceAll("\u001b\\[[0-9;]*[HJK]", "") should not include "\u001b"
    }

    "empty the terminal before the first frame" in {
      frame.clear shouldBe s"${Escape}2J"
    }
  }
}

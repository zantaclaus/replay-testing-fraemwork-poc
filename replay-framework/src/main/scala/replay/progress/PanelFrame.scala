package replay.progress

import com.google.inject.Inject
import com.google.inject.Singleton

// R16, the panel on a terminal: from the lines of a screen to the characters that draw them in place.
// It is pure. A frame has no line end, so nothing scrolls, and it changes no mode of the terminal, so a session that
// is stopped leaves nothing to restore.
@Singleton
class PanelFrame @Inject() () {

  private val Escape = "\u001b["
  private val ClearLine = s"${Escape}K"
  private val ClearBelow = s"${Escape}J"

  // Before the first frame: an empty terminal, so that no older output stays between the lines.
  val clear: String = s"${Escape}2J"

  // Every line is written at its own place, and what an older, longer frame left is cleared: the rest of each line,
  // and everything below the last one. The cursor waits under the screen, so what is printed next comes there.
  def draw(screen: Vector[String]): String = {
    val lines = screen.zipWithIndex.map { case (line, index) => s"${at(index + 1)}$line$ClearLine" }
    s"${lines.mkString}${at(screen.size + 1)}$ClearBelow"
  }

  private def at(row: Int): String = s"$Escape$row;1H"
}

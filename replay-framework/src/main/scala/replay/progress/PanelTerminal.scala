package replay.progress

import com.google.inject.Inject
import com.google.inject.Singleton

// R16, the terminal of the session, for the live panel. A frame goes out as it is, without the logging helper: no
// time in front and no line end.
// It goes to the error stream, where the lines of the tool go too. So a frame and a line reach the terminal in the
// order in which they were written, and the result lines can never come before the last screen.
@Singleton
class PanelTerminal @Inject() () {

  def write(frame: String): Unit = {
    Console.err.print(frame)
    Console.err.flush()
  }
}

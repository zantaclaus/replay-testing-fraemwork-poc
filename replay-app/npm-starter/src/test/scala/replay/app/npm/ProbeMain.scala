package replay.app.npm

import java.nio.file.Files
import java.nio.file.Paths

// A program for SystemProgramsSpec. It ends with the exit code that its first argument names. Its second argument
// says what it does before: "print" prints its arguments, "write" writes the file probe.txt into its working folder,
// and "wait" does not end for two minutes.
object ProbeMain {

  def main(arguments: Array[String]): Unit = {
    arguments.lift(1) match {
      case Some("print") => println("probe " + arguments.mkString(" "))
      case Some("write") =>
        Files.writeString(Paths.get("probe.txt"), "written by the probe")
        ()
      case Some("wait") => Thread.sleep(120000)
      case _ => ()
    }
    sys.exit(arguments.headOption.flatMap(_.toIntOption).getOrElse(0))
  }
}

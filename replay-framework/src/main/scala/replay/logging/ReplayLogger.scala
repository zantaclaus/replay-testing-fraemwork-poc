package replay.logging

import java.lang.System.Logger
import java.lang.System.Logger.Level
import replay.model.NoPrint

// The project logging helper. It writes through the JDK's System.Logger, so the framework needs no logging library.
final class ReplayLogger private (underlying: Logger) {

  def info(message: String, values: Any*): Unit = write(level = Level.INFO, message = message, values = values)

  def warn(message: String, values: Any*): Unit = write(level = Level.WARNING, message = message, values = values)

  def error(message: String, values: Any*): Unit = write(level = Level.ERROR, message = message, values = values)

  private def write(level: Level, message: String, values: Seq[Any]): Unit =
    if (values.exists { case _: NoPrint[_] => true; case _ => false })
      underlying.log(Level.WARNING, ReplayLogger.Refused)
    else underlying.log(level, (message +: values.map(_.toString)).mkString(" "))
}

object ReplayLogger {
  val Refused = "refused to log a no-print value"

  // A line on the console: the time, the level, the text.
  val LineFormat = "%1$tT %4$-7s %5$s%n"

  // Must run before the first logger is created: java.util.logging reads the format once.
  def configure(): Unit = {
    System.setProperty("java.util.logging.SimpleFormatter.format", LineFormat)
    ()
  }

  def of(owner: Class[_]): ReplayLogger = new ReplayLogger(System.getLogger(owner.getName))
}

trait Logging {
  protected val log: ReplayLogger = ReplayLogger.of(getClass)
}

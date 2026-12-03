package replay.logging

import com.google.inject.Inject
import com.google.inject.Singleton
import java.io.Writer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.logging.Formatter
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import replay.store.DataLayout
import scala.util.Try

// R16: the lines of a session, in a file of its folder. While the live panel has the terminal, the file is the only
// place where they are. A line reads there as it reads on the console.
// S2: the file gets what the console would get, so it holds counts and never data.
// It hangs on the root of java.util.logging, which every logger of the JVM writes to: one command per JVM.
@Singleton
class SessionLog @Inject() (dataLayout: DataLayout) {

  // A command prints a few lines before its session has a folder. Many more would be a mistake, and are let go.
  private val MaxKept = 1000
  private val root = Logger.getLogger("")

  private var kept: Vector[String] = Vector.empty
  private var open: Option[Writer] = None
  private var silenced: Vector[(Handler, Level)] = Vector.empty

  // The format of the console, with the same pieces in the same order as java.util.logging gives them.
  private val lineFormat: Formatter = new Formatter {
    override def format(record: LogRecord): String =
      String.format(
        Locale.ROOT,
        ReplayLogger.LineFormat,
        ZonedDateTime.ofInstant(record.getInstant, ZoneId.systemDefault()),
        "",
        record.getLoggerName,
        record.getLevel.getName,
        formatMessage(record),
        ""
      )
  }

  private val handler: Handler = new Handler {
    override def publish(record: LogRecord): Unit = write(lineFormat.format(record))
    override def flush(): Unit = ()
    override def close(): Unit = ()
  }

  def file(session: String): Path = dataLayout.consoleLog(session)

  // From here on every line of the command is kept, until its session has a folder.
  def keep(): Unit = synchronized {
    if (root.getHandlers.contains(handler)) () else root.addHandler(handler)
  }

  // The lines that were kept go into the file first, and every later line follows at once. A session that is
  // resumed goes on in its file.
  // R12: a file that cannot be written never stops the session. Its lines are then on the console only.
  def writeTo(session: String): Unit = synchronized {
    open.foreach(writer => Try(writer.close()))
    open = Try {
      val path = file(session)
      Files.createDirectories(path.getParent)
      val writer =
        Files.newBufferedWriter(path, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
      kept.foreach(line => writer.write(line))
      writer.flush()
      writer
    }.toOption
    kept = Vector.empty
  }

  // The live panel takes the terminal: the lines go to the file only, until the terminal is given back.
  def leaveTerminal(): Unit = synchronized {
    if (silenced.isEmpty) {
      silenced = root.getHandlers.toVector.filterNot(_ == handler).map(other => other -> other.getLevel)
      silenced.foreach { case (other, _) => other.setLevel(Level.OFF) }
    }
  }

  def backToTerminal(): Unit = synchronized {
    silenced.foreach { case (other, level) => other.setLevel(level) }
    silenced = Vector.empty
  }

  // The command has ended. Lines that never got a file are let go: a dry run has no session folder.
  def close(): Unit = synchronized {
    backToTerminal()
    root.removeHandler(handler)
    open.foreach(writer => Try(writer.close()))
    open = None
    kept = Vector.empty
  }

  private def write(line: String): Unit = synchronized {
    open match {
      case Some(writer) =>
        Try {
          writer.write(line)
          writer.flush()
        }
        ()
      case None => kept = (kept :+ line).takeRight(MaxKept)
    }
  }
}

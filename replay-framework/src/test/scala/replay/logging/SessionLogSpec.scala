package replay.logging

import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.store.DataLayout
import scala.jdk.CollectionConverters._

class SessionLogSpec extends AnyWordSpec with Matchers {

  private val Session = "20261203-134758-edfa"
  private val log = ReplayLogger.of(classOf[SessionLogSpec])
  private val root = Logger.getLogger("")

  // A console of the spec: a handler at the root of java.util.logging, as the real console is one.
  private final class Console extends Handler {
    private var got = Vector.empty[String]

    def lines: Vector[String] = synchronized(got)

    override def publish(record: LogRecord): Unit = synchronized {
      if (isLoggable(record)) got = got :+ record.getMessage
    }
    override def flush(): Unit = ()
    override def close(): Unit = ()
  }

  // A session log whose file is in a folder of its own. The log is closed and the console is taken away after
  // `body`, so that the next case starts with the root as it was.
  private final class Fixture {
    private val dataRoot = Files.createTempDirectory("replay-session-log-spec")
    val sessions: Path = dataRoot.resolve("sessions")
    val file: Path = sessions.resolve(Session).resolve("console.log")
    val console = new Console
    val sessionLog: SessionLog = {
      val dataLayout = mock(classOf[DataLayout])
      doReturn(file).when(dataLayout).consoleLog(Session)
      new SessionLog(dataLayout)
    }

    def written: Vector[String] = Files.readAllLines(file).asScala.toVector

    // The lines of the file without the time in front: the level and the text.
    def lines: Vector[String] = written.map(_.drop("22:15:04 ".length))

    def use[A](body: => A): A = {
      console.setLevel(Level.INFO)
      root.addHandler(console)
      try body
      finally {
        sessionLog.close()
        root.removeHandler(console)
      }
    }
  }

  "SessionLog" should {
    "keep the lines of a command until its session has a folder, then write them and every later line at once" in {
      val fixture = new Fixture
      fixture.use {
        fixture.sessionLog.keep()
        log.info("replay      session 20261203-134758-edfa · agent sample")
        log.warn("store       the store is nearly full")
        val before = Files.exists(fixture.sessions)
        fixture.sessionLog.writeTo(Session)
        log.info("pulling     0 of 6 hours")
        log.error("IO: the disk is full")

        before shouldBe false
        fixture.lines shouldBe Vector(
          "INFO    replay      session 20261203-134758-edfa · agent sample",
          "WARNING store       the store is nearly full",
          "INFO    pulling     0 of 6 hours",
          "SEVERE  IO: the disk is full"
        )
      }
    }

    "write a line as the console prints it: the time, the level and the text" in {
      val fixture = new Fixture
      fixture.use {
        fixture.sessionLog.keep()
        fixture.sessionLog.writeTo(Session)
        log.info("result      14,223 recorded runs")

        fixture.written.map(_.replaceAll("""^\d\d:\d\d:\d\d """, "<time> ")) shouldBe
          Vector("<time> INFO    result      14,223 recorded runs")
      }
    }

    "keep no line before it is told to" in {
      val fixture = new Fixture
      fixture.use {
        log.info("cleaned     2 old sessions")
        fixture.sessionLog.keep()
        fixture.sessionLog.writeTo(Session)

        fixture.lines shouldBe Vector.empty
      }
    }

    "go on in the file of a session that is resumed" in {
      val fixture = new Fixture
      fixture.use {
        Files.createDirectories(fixture.file.getParent)
        Files.writeString(fixture.file, "09:00:00 INFO    replay      session 20261203-134758-edfa\n")
        fixture.sessionLog.keep()
        log.info("replay      session 20261203-134758-edfa")
        fixture.sessionLog.writeTo(Session)

        fixture.lines shouldBe Vector(
          "INFO    replay      session 20261203-134758-edfa",
          "INFO    replay      session 20261203-134758-edfa"
        )
      }
    }

    "take the lines away from the console while the live panel has the terminal, and give them back after" in {
      val fixture = new Fixture
      fixture.use {
        fixture.sessionLog.keep()
        fixture.sessionLog.writeTo(Session)
        log.info("store       6 hours to pull")
        fixture.sessionLog.leaveTerminal()
        val levelUnderPanel = fixture.console.getLevel
        log.info("pulling     0 of 6 hours")
        log.warn("hour 2026112714 pull STALLED")
        fixture.sessionLog.backToTerminal()
        log.info("result      14,223 recorded runs")

        (levelUnderPanel, fixture.console.getLevel) shouldBe ((Level.OFF, Level.INFO))
        fixture.console.lines shouldBe Vector("store       6 hours to pull", "result      14,223 recorded runs")
        fixture.lines shouldBe Vector(
          "INFO    store       6 hours to pull",
          "INFO    pulling     0 of 6 hours",
          "WARNING hour 2026112714 pull STALLED",
          "INFO    result      14,223 recorded runs"
        )
      }
    }

    "remember the level of the console only once when the terminal is left twice" in {
      val fixture = new Fixture
      fixture.use {
        fixture.sessionLog.leaveTerminal()
        fixture.sessionLog.leaveTerminal()
        fixture.sessionLog.backToTerminal()

        fixture.console.getLevel shouldBe Level.INFO
      }
    }

    "never stop the session when the file cannot be written: the lines are then on the console only" in {
      val fixture = new Fixture
      fixture.use {
        // Made-up disk problem: a file lies where the folders of the sessions are.
        Files.writeString(fixture.sessions, "in the way")
        fixture.sessionLog.keep()
        log.info("replay      session 20261203-134758-edfa")
        fixture.sessionLog.writeTo(Session)
        log.info("pulling     0 of 6 hours")

        Files.exists(fixture.file) shouldBe false
        fixture.console.lines shouldBe Vector("replay      session 20261203-134758-edfa", "pulling     0 of 6 hours")
      }
    }

    "let go of the oldest lines when a command prints very many before its session has a folder" in {
      val fixture = new Fixture
      fixture.use {
        fixture.sessionLog.keep()
        (1 to 1003).foreach(number => log.info(s"line $number"))
        fixture.sessionLog.writeTo(Session)

        fixture.lines shouldBe (4 to 1003).toVector.map(number => s"INFO    line $number")
      }
    }

    "write nothing more once it is closed, give the console back, and let go of lines that never had a file" in {
      val fixture = new Fixture
      fixture.use {
        fixture.sessionLog.keep()
        log.info("dry run     nothing was pulled")
        fixture.sessionLog.leaveTerminal()
        fixture.sessionLog.close()
        log.info("after the command")
        fixture.sessionLog.keep()
        fixture.sessionLog.writeTo(Session)
        log.info("replay      session 20261203-134758-edfa")
        fixture.sessionLog.close()
        log.info("after the second command")

        fixture.console.getLevel shouldBe Level.INFO
        fixture.lines shouldBe Vector("INFO    replay      session 20261203-134758-edfa")
      }
    }

    "name the file of a session" in {
      val fixture = new Fixture

      fixture.sessionLog.file(Session) shouldBe fixture.file
    }
  }
}

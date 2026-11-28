package replay.logging

import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.atLeastOnce
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.NoPrint
import scala.jdk.CollectionConverters._

class ReplayLoggerSpec extends AnyWordSpec with Matchers {

  private val FormatProperty = "java.util.logging.SimpleFormatter.format"

  // What reaches java.util.logging, which is behind System.Logger, while `write` runs: the level and the text.
  private def logged(write: ReplayLogger => Unit): Vector[(Level, String)] = {
    val owner = classOf[ReplayLoggerSpec]
    val handler = mock(classOf[Handler])
    // Held here, because java.util.logging itself keeps only a weak reference to a logger.
    val platformLogger = Logger.getLogger(owner.getName)
    platformLogger.setLevel(Level.ALL)
    platformLogger.setUseParentHandlers(false)
    platformLogger.addHandler(handler)
    try write(ReplayLogger.of(owner))
    finally platformLogger.removeHandler(handler)
    val records = ArgumentCaptor.forClass(classOf[LogRecord])
    verify(handler, atLeastOnce()).publish(records.capture())
    records.getAllValues.asScala.toVector.map(record => record.getLevel -> record.getMessage)
  }

  "ReplayLogger" should {
    "write a message at the level that was asked for" in {
      logged { log =>
        log.info("sync started")
        log.warn("the store is nearly full")
        log.error("sync failed")
      } shouldBe Vector(
        Level.INFO -> "sync started",
        Level.WARNING -> "the store is nearly full",
        Level.SEVERE -> "sync failed"
      )
    }

    "add the values to the message, separated by spaces" in {
      logged(_.info("synced", 3, "hours in", 1.5, "s")) shouldBe Vector(Level.INFO -> "synced 3 hours in 1.5 s")
    }

    "refuse to write a no-print value, and warn about it" in {
      logged(_.info("subject", NoPrint(424242L))) shouldBe Vector(Level.WARNING -> "refused to log a no-print value")
    }

    "refuse a no-print value at every level and at any place among the values" in {
      logged { log =>
        log.warn("run", "r-1", NoPrint(424242L), "failed")
        log.error("login", NoPrint("made-up"))
      } shouldBe Vector(
        Level.WARNING -> "refused to log a no-print value",
        Level.WARNING -> "refused to log a no-print value"
      )
    }

    "never write what a no-print value inside another value holds" in {
      logged(_.info("subject", Some(NoPrint(424242L)))) shouldBe Vector(Level.INFO -> "subject Some(<no-print>)")
    }

    "set a log line of time, level and message" in {
      val before = Option(System.getProperty(FormatProperty))
      try {
        ReplayLogger.configure()

        // The arguments that java.util.logging.SimpleFormatter gives the format: time, source, logger, level,
        // message, stack trace.
        String.format(
          System.getProperty(FormatProperty),
          ZonedDateTime.of(2026, 11, 28, 7, 5, 9, 0, ZoneOffset.UTC),
          "replay.cli.ReplayCommand run",
          "replay.cli.ReplayCommand",
          "INFO",
          "synced 3 hours",
          ""
        ) shouldBe s"07:05:09 INFO    synced 3 hours${System.lineSeparator()}"
      } finally before.fold(System.clearProperty(FormatProperty))(System.setProperty(FormatProperty, _))
    }
  }
}

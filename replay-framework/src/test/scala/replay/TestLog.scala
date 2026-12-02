package replay

import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.atLeast
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import scala.jdk.CollectionConverters._

object TestLog {

  // Runs `body`, and gives its result with every line that the class `owner` logged meanwhile: level and text.
  def of[A](owner: Class[_])(body: => A): (A, Vector[(Level, String)]) = {
    val handler = mock(classOf[Handler])
    // Held here, because java.util.logging itself keeps only a weak reference to a logger.
    val platformLogger = Logger.getLogger(owner.getName)
    platformLogger.setLevel(Level.ALL)
    platformLogger.setUseParentHandlers(false)
    platformLogger.addHandler(handler)
    val result =
      try body
      finally {
        platformLogger.removeHandler(handler)
        platformLogger.setUseParentHandlers(true)
      }
    val records = ArgumentCaptor.forClass(classOf[LogRecord])
    verify(handler, atLeast(0)).publish(records.capture())
    result -> records.getAllValues.asScala.toVector.map(record => record.getLevel -> record.getMessage)
  }
}

package replay.mock

import com.google.inject.Inject
import com.google.inject.Singleton
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicLong
import replay.config.ReplaySettings
import replay.model.ReplayError
import scala.jdk.CollectionConverters._
import scala.util.Try
import scala.util.Using

// Counts the queries that run right now against the stand-in warehouse, across all worker JVMs.
// It lets the stand-in slow down under load, and refuse a query above the cap like a real resource limit (N2).
@Singleton
class QuerySlots @Inject() (replaySettings: ReplaySettings) {

  private val directory = replaySettings.dataRoot.resolve("mock-warehouse").resolve("slots")
  private val pid = ProcessHandle.current().pid()

  def acquire(): Either[ReplayError, Path] =
    Try {
      Files.createDirectories(directory)
      Files.createFile(directory.resolve(s"$pid-${QuerySlots.sequence.incrementAndGet()}"))
    }.toEither.left
      .map(error => ReplayError.Io(s"stand-in warehouse cannot take a query slot: ${error.getMessage}"))
      .flatMap { slot =>
        val running = active
        if (running <= replaySettings.mock.sourceModel.maxConcurrentQueries) Right(slot)
        else {
          release(slot)
          Left(
            ReplayError.Io(
              s"stand-in warehouse refused the query: $running concurrent queries, " +
                s"the cap is ${replaySettings.mock.sourceModel.maxConcurrentQueries}"
            )
          )
        }
      }

  def release(slot: Path): Unit = {
    Try(Files.deleteIfExists(slot))
    ()
  }

  // A slot of a process that died is not counted, and is removed.
  def active: Int =
    Using(Files.list(directory))(_.iterator().asScala.toVector).getOrElse(Vector.empty).count { slot =>
      val owner = slot.getFileName.toString.takeWhile(_ != '-').toLongOption
      val alive = owner.exists(ownerPid => ProcessHandle.of(ownerPid).map[Boolean](_.isAlive).orElse(false))
      if (alive) true
      else {
        release(slot)
        false
      }
    }
}

object QuerySlots {
  // One counter for the whole JVM: two instances must never give the same name to a slot.
  private val sequence = new AtomicLong(0)
}

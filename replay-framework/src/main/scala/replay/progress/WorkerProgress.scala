package replay.progress

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.syntax.EncoderOps
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import replay.config.ReplaySettings
import replay.model.HourId
import replay.model.UnitProgress
import scala.util.Try

// R16, in a worker JVM: the counters of its step, and the file that tells the scheduler about them.
// The file is written on a timer, also when nothing changed, so a fresh file means that this JVM is alive.
// R12: a file that cannot be written never stops the step.
@Singleton
class WorkerProgress @Inject() (replaySettings: ReplaySettings) {

  import WorkerProgress.Target

  private val pid = ProcessHandle.current().pid()
  private val target = new AtomicReference[Option[Target]](None)
  private val phase = new AtomicReference[String](UnitProgress.Starting)
  private val runsTotal = new AtomicLong(0L)
  private val runsDone = new AtomicLong(0L)
  private val bytesDone = new AtomicLong(0L)
  private val rows = new AtomicLong(0L)
  private val bytes = new AtomicLong(0L)

  // Without this call the counters still count, and no file is written: replayRun and replayProbe run that way.
  def start(file: Path, step: String, hour: HourId): Unit = {
    target.set(Some(Target(file = file, step = step, hour = hour.key)))
    Try(Files.createDirectories(file.getParent))
    val scheduled = Executors.newSingleThreadScheduledExecutor { (task: Runnable) =>
      val thread = new Thread(task, "replay-progress")
      thread.setDaemon(true)
      thread
    }
    scheduled.scheduleAtFixedRate(
      () => write(),
      0L,
      replaySettings.progress.workerIntervalMs,
      TimeUnit.MILLISECONDS
    )
    ()
  }

  // A step to the next phase is written at once: the scheduler should not wait for the timer to see it.
  def enter(next: String): Unit = {
    phase.set(next)
    write()
  }

  def expectRuns(total: Long): Unit = runsTotal.set(total)

  def rowReceived(): Unit = {
    rows.incrementAndGet()
    ()
  }

  def bytesReceived(count: Long): Unit = {
    bytes.addAndGet(count)
    ()
  }

  // The runs of a complete batch are in the pack now, and so are all bytes received so far.
  def runsWritten(count: Long): Unit = {
    bytesDone.set(bytes.get)
    runsDone.addAndGet(count)
    ()
  }

  def runReplayed(): Unit = {
    runsDone.incrementAndGet()
    ()
  }

  private def current(step: String, hour: String): UnitProgress =
    UnitProgress(
      step = step,
      hour = hour,
      pid = pid,
      at = System.currentTimeMillis(),
      phase = phase.get,
      runsTotal = runsTotal.get,
      runsDone = runsDone.get,
      bytesDone = bytesDone.get,
      rows = rows.get,
      bytes = bytes.get
    )

  // The file is replaced in one step, as a pack is: the scheduler never reads half a file.
  private def write(): Unit = synchronized {
    target.get.foreach { to =>
      Try {
        val fresh = to.file.resolveSibling(to.file.getFileName.toString + WorkerProgress.FreshSuffix)
        Files.writeString(fresh, current(step = to.step, hour = to.hour).asJson.noSpaces, StandardCharsets.UTF_8)
        Files.move(fresh, to.file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
      }
    }
  }
}

object WorkerProgress {
  private val FreshSuffix = ".new"

  private final case class Target(
      file: Path,
      step: String,
      hour: String
  )
}

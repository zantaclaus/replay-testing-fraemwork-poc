package replay.session

import com.google.inject.Inject
import com.google.inject.Singleton
import java.lang.management.ManagementFactory
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import replay.config.ReplaySettings
import scala.util.Try

// R13: a worker JVM writes its own heap use over time next to its results.
@Singleton
class WorkerHeapSampler @Inject() (replaySettings: ReplaySettings) {

  private val BytesPerMb = 1024L * 1024

  def start(file: Path): Unit = {
    Try(Files.createDirectories(file.getParent))
    val scheduled = Executors.newSingleThreadScheduledExecutor { (task: Runnable) =>
      val thread = new Thread(task, "replay-heap")
      thread.setDaemon(true)
      thread
    }
    scheduled.scheduleAtFixedRate(
      () => {
        val heapMb = ManagementFactory.getMemoryMXBean.getHeapMemoryUsage.getUsed / BytesPerMb
        Try(
          Files.writeString(
            file,
            s"${System.currentTimeMillis()},$heapMb\n",
            StandardCharsets.UTF_8,
            StandardOpenOption.CREATE,
            StandardOpenOption.APPEND
          )
        )
        ()
      },
      0L,
      replaySettings.workerHeapIntervalMs,
      TimeUnit.MILLISECONDS
    )
    ()
  }
}

object WorkerHeapSampler {
  def fileName(step: String): String = s"$step-heap.csv"
}

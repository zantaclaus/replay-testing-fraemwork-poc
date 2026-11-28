package replay.session

import com.google.inject.Inject
import com.google.inject.Singleton
import java.lang.management.ManagementFactory
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import replay.config.ReplaySettings
import replay.store.DataLayout
import scala.jdk.CollectionConverters._
import scala.util.Try
import scala.util.Using

// R13: writes heap, process memory and disk use over time to resources.csv, so that two sessions can be compared
// on cost as well as on speed. S4: the numbers come from JVM metrics and from `ps`, never from a heap dump.
@Singleton
class ResourceSampler @Inject() (
    replaySettings: ReplaySettings,
    dataLayout: DataLayout,
    workerLauncher: WorkerLauncher
) {

  private val BytesPerMb = 1024L * 1024
  private var timer: Option[ScheduledExecutorService] = None

  def start(session: String): Unit = {
    val file = dataLayout.sessionDirectory(session).resolve(DataLayout.ResourcesFile)
    // A resumed session goes on in the file it has. The chart shows the pause as a break in the line.
    Try {
      Files.createDirectories(file.getParent)
      if (Files.exists(file)) () else Files.writeString(file, ResourceSampler.Header + "\n")
    }
    val scheduled = Executors.newSingleThreadScheduledExecutor { (task: Runnable) =>
      val thread = new Thread(task, "replay-resources")
      thread.setDaemon(true)
      thread
    }
    scheduled.scheduleAtFixedRate(
      () => sample(file),
      0L,
      replaySettings.resourceIntervalMs,
      TimeUnit.MILLISECONDS
    )
    timer = Some(scheduled)
  }

  def stop(session: String): Unit = {
    // A sample that is being written is finished first, so that two samples never write at the same time.
    timer.foreach { scheduled =>
      scheduled.shutdown()
      scheduled.awaitTermination(ResourceSampler.StopWaitSeconds, TimeUnit.SECONDS)
    }
    timer = None
    sample(dataLayout.sessionDirectory(session).resolve(DataLayout.ResourcesFile))
  }

  // A value that cannot be measured is left empty. The chart then shows a gap instead of a wrong number.
  private def sample(file: Path): Unit = {
    val heapMb = ManagementFactory.getMemoryMXBean.getHeapMemoryUsage.getUsed / BytesPerMb
    val pids = ProcessHandle.current().pid() +: workerLauncher.runningPids
    val line = Vector(
      System.currentTimeMillis().toString,
      heapMb.toString,
      processMemoryMb(pids).fold("")(_.toString),
      pids.size.toString,
      diskMb.fold("")(_.toString)
    ).mkString(",")
    Try(Files.writeString(
      file,
      line + "\n",
      StandardCharsets.UTF_8,
      StandardOpenOption.CREATE,
      StandardOpenOption.APPEND
    ))
    ()
  }

  // The resident memory of the scheduler and of every worker JVM that runs right now, as the operating system sees it.
  private def processMemoryMb(pids: Vector[Long]): Option[Long] =
    Try {
      val process = new ProcessBuilder("ps", "-o", "rss=", "-p", pids.mkString(",")).redirectErrorStream(true).start()
      val kilobytes = Using.resource(scala.io.Source.fromInputStream(process.getInputStream)) { output =>
        output.getLines().flatMap(_.trim.toLongOption).sum
      }
      process.waitFor()
      kilobytes / 1024
    }.toOption.filter(_ > 0)

  private def diskMb: Option[Long] =
    Using(Files.walk(dataLayout.dataRoot)) { walk =>
      walk.iterator().asScala.map(file => Try(if (Files.isRegularFile(file)) Files.size(file) else 0L).getOrElse(0L)).sum
    }.toOption.map(_ / BytesPerMb)
}

object ResourceSampler {
  val Header = "epochMs,schedulerHeapMb,processMb,jvms,diskMb"
  private val StopWaitSeconds = 10L
}

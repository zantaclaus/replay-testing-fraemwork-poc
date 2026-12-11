package replay.app.run

import java.time.Clock
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import org.slf4j.LoggerFactory
import replay.app.db.ReplayRepository

// One replay runs at a time, and the others wait in the order they were asked. The database knows which ones wait,
// so a restart of the App loses none of them.
final class ReplayQueue(repository: ReplayRepository, runner: ReplayRunner, clock: Clock) {

  private val log = LoggerFactory.getLogger(getClass)

  private val worker: ExecutorService = Executors.newSingleThreadExecutor { (task: Runnable) =>
    val thread = new Thread(task, "replay-queue")
    thread.setDaemon(true)
    thread
  }

  // When the App starts. A replay that was running when the App stopped cannot be picked up again, so it fails
  // with a reason. Every replay that waited is queued again.
  def recover(): Unit = {
    val interrupted = repository.failRunning(failure = ReplayQueue.Interrupted, at = clock.instant())
    val waiting = repository.queued()
    if (interrupted > 0 || waiting.nonEmpty)
      log.info(s"after the restart: $interrupted replays were running and failed, ${waiting.size} replays wait")
    waiting.foreach(replay => add(replay.id))
  }

  def add(id: String): Unit = worker.execute(() => runner.run(id))

  def stop(): Unit = {
    worker.shutdownNow()
    ()
  }
}

object ReplayQueue {
  // How many replays run at the same time. The page of a waiting replay tells it to the user.
  val Workers = 1

  val Interrupted = "The App stopped while this replay was running."
}

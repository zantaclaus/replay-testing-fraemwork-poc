package replay.app

import java.util.concurrent.CountDownLatch
import org.slf4j.LoggerFactory
import replay.app.config.AppConfig

object Main {

  private val SetupExit = 10

  def main(arguments: Array[String]): Unit = {
    val log = LoggerFactory.getLogger(getClass)
    val started = for {
      config <- AppConfig.load()
      app <- ReplayApp.start(config = config, environment = sys.env)
    } yield config -> app
    started match {
      case Right((config, app)) =>
        sys.addShutdownHook(app.stop())
        log.info(s"Replay App demo: http://${config.host}:${app.port} (data in ${config.home})")
        // The main thread has nothing more to do. It waits, so that the App runs until the JVM is told to stop.
        new CountDownLatch(1).await()
      case Left(problem) =>
        log.error(problem)
        sys.exit(SetupExit)
    }
  }
}

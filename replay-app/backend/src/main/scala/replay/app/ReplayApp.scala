package replay.app

import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.util.concurrent.Executors
import replay.app.config.AppConfig
import replay.app.db.Database
import replay.app.db.ReplayRepository
import replay.app.http.HttpServer
import replay.app.image.FolderImageCatalog
import replay.app.image.HandlerLister
import replay.app.run.FrameworkFiles
import replay.app.run.LocalChildJvm
import replay.app.run.ReplayQueue
import replay.app.run.ReplayRunner
import replay.app.service.ReplayService
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.duration.DurationInt
import scala.util.Try

// The App that runs: where it listens, and how to stop it.
final class RunningApp(val port: Int, stopAll: () => Unit) {
  def stop(): Unit = stopAll()
}

// Builds the App from its settings and starts it. Every part gets what it needs through its constructor.
object ReplayApp {

  private val HttpThreads = 8
  private val StopLimit = 10.seconds

  def start(config: AppConfig, environment: Map[String, String]): Either[String, RunningApp] =
    for {
      _ <- outsideGit(config.home)
      _ <- Either.cond(
        HandlerLister.runtimeJars(config.runtimeLib).nonEmpty,
        (),
        s"the folder ${config.runtimeLib} holds no jars of the framework. Start the App with " +
          "./gradlew :replay-app-backend:run, or build the folder with ./gradlew :replay-app-backend:replayRuntimeLib"
      )
      app <- Try(build(config = config, environment = environment)).toEither.left
        .map(error => s"the App cannot start: $error")
    } yield app

  private def build(config: AppConfig, environment: Map[String, String]): RunningApp = {
    Files.createDirectories(config.dataRoot)
    Files.createDirectories(config.replaysRoot)
    Files.createDirectories(config.home.resolve("db"))

    val clock = Clock.systemUTC()
    val database = Database.open(url = config.databaseUrl, environment = environment)
    database.migrate()
    val repository = new ReplayRepository(database)
    val imageCatalog = new FolderImageCatalog(config.imagesRoot)
    val childJvm = new LocalChildJvm(config.productionZone)
    val frameworkFiles = new FrameworkFiles(config.dataRoot)
    val handlerLister = new HandlerLister(
      imageCatalog = imageCatalog,
      childJvm = childJvm,
      runtimeLib = config.runtimeLib,
      workDirectory = config.home
    )
    val runner = new ReplayRunner(
      config = config,
      repository = repository,
      imageCatalog = imageCatalog,
      childJvm = childJvm,
      frameworkFiles = frameworkFiles,
      clock = clock
    )
    val queue = new ReplayQueue(repository = repository, runner = runner, clock = clock)
    val service = new ReplayService(
      config = config,
      repository = repository,
      imageCatalog = imageCatalog,
      handlerLister = handlerLister,
      enqueue = queue.add,
      frameworkFiles = frameworkFiles,
      clock = clock
    )
    val httpPool = Executors.newFixedThreadPool(
      HttpThreads,
      (task: Runnable) => {
        val thread = new Thread(task, "replay-app-http")
        thread.setDaemon(true)
        thread
      }
    )
    val server = new HttpServer(config = config, service = service, blocking = ExecutionContext.fromExecutor(httpPool))

    // The server first: when its port is taken, the App stops before any replay starts.
    val binding = server.start()
    queue.recover()
    new RunningApp(
      port = binding.port,
      stopAll = () => {
        runner.stop()
        Try(Await.result(binding.stop(), StopLimit))
        childJvm.stopAll()
        queue.stop()
        httpPool.shutdownNow()
        database.stop()
      }
    )
  }

  // Recorded data must never enter a repository. The framework refuses a data root inside a git work tree when a
  // replay starts. The App refuses its whole home folder already when it starts.
  private def outsideGit(home: Path): Either[String, Unit] =
    Iterator
      .unfold(Option(home.toAbsolutePath.normalize))(_.map(folder => folder -> Option(folder.getParent)))
      .find(folder => Files.exists(folder.resolve(".git")))
      .map { workTree =>
        s"the home folder $home is inside the git work tree $workTree. Recorded data must stay outside any " +
          "repository: choose another folder with the setting replayApp.home"
      }
      .toLeft(())
}

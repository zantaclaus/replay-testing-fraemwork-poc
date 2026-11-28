package replay.cli

import cats.data.EitherT
import java.util.Locale
import com.google.inject.Guice
import replay.adapter.AdapterRegistry
import replay.config.ReplayOptions
import replay.config.ReplaySettings
import replay.logging.ReplayLogger
import replay.model.ExitCode
import replay.model.ReplayError
import scala.concurrent.Await
import scala.concurrent.Future
import scala.concurrent.duration.Duration
import scala.util.Try

trait Command {
  def run(): EitherT[Future, ReplayError, Unit]
}

// What every command does first: read the options, find the adapter, load the settings, build the framework.
// The exit code says what kind of problem stopped the tool. Mismatches never do (N7).
object Bootstrap {
  private val Sources = Set(ReplayModule.Synthetic, ReplayModule.Jdbc)

  def exit(arguments: Array[String], command: Class[_ <: Command]): Unit = {
    ReplayLogger.configure()
    val log = ReplayLogger.of(command)
    val code = run(arguments = arguments.toSeq, command = command).fold(
      error => {
        log.error(s"${error.getClass.getSimpleName.toUpperCase(Locale.ROOT)}: ${error.message}")
        error.exitCode
      },
      _ => ExitCode.Ok
    )
    sys.exit(code.code)
  }

  def run(arguments: Seq[String], command: Class[_ <: Command]): Either[ReplayError, Unit] = {
    // The log lines of the tool read the same on every machine: 1,234.5 and never 1.234,5.
    Locale.setDefault(Locale.ROOT)
    for {
      options <- ReplayOptions.parse(arguments)
      agent <- options.require("agent")
      adapter <- AdapterRegistry.find(agent)
      settings <- ReplaySettings.load(options = options, adapterSettings = adapter.fixedSettings)
      _ <- Either.cond(
        Sources.contains(settings.sourceKind),
        (),
        ReplayError.Setup(s"unknown source '${settings.sourceKind}'. Use 'synthetic' or 'jdbc'")
      )
      injector <-
        Try(Guice.createInjector(new ReplayModule(settings = settings, adapter = adapter, options = options))).toEither.left
          .map(error => ReplayError.Fatal(s"the framework cannot start: $error"))
      _ <- Try(Await.result(injector.getInstance(command).run().value, Duration.Inf)).toEither.left
        .map[ReplayError](error => ReplayError.Fatal(s"$error"))
        .flatten
    } yield ()
  }
}

package replay.replayer

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Inject
import com.google.inject.Injector
import com.google.inject.Key
import com.google.inject.Provider
import com.google.inject.Scopes
import com.google.inject.Singleton
import com.google.inject.Stage
import com.google.inject.spi.HasDependencies
import com.google.inject.util.Modules
import replay.adapter.BoundaryFake
import replay.adapter.ReplayAdapter
import replay.config.ReplaySettings
import replay.model.ReplayError
import replay.recording.CurrentRecording
import replay.wiring.EngineWiring
import scala.annotation.tailrec
import scala.jdk.CollectionConverters._
import scala.util.Try

final case class ReplayWiring(
    injector: Injector,
    recording: CurrentRecording
)

// R4: builds the agent's production object graph, with only the boundary types replaced by the adapter's fakes.
@Singleton
class ProductionWiring @Inject() (
    replayAdapter: ReplayAdapter,
    replaySettings: ReplaySettings,
    engineWiring: EngineWiring,
    currentRecordingProvider: Provider[CurrentRecording]
) {

  def build(): Either[ReplayError, ReplayWiring] =
    for {
      _ <- engineWiring.checkTypes(replayAdapter.taskPath)
      _ <- checkFakes(replayAdapter.boundaryFakes)
      recording = currentRecordingProvider.get()
      injector <- createInjector(recording)
      _ <- audit(injector)
    } yield ReplayWiring(injector = injector, recording = recording)

  private def checkFakes(fakes: Seq[BoundaryFake]): Either[ReplayError, Unit] = {
    val problems = fakes.flatMap { fake =>
      if (fake.boundary.isInterface && fake.boundary.isAssignableFrom(fake.fake)) None
      else Some(s"${fake.fake.getName} must implement the interface ${fake.boundary.getName}")
    }
    if (problems.isEmpty) Right(()) else Left(ReplayError.Setup(problems.mkString("; ")))
  }

  private def createInjector(recording: CurrentRecording): Either[ReplayError, Injector] = {
    val overrides = new AbstractModule {
      override def configure(): Unit = {
        bind(classOf[CurrentRecording]).toInstance(recording)
        replayAdapter.boundaryFakes.foreach { fake =>
          bind(fake.boundary.asInstanceOf[Class[AnyRef]])
            .to(fake.fake.asInstanceOf[Class[AnyRef]])
            .in(Scopes.SINGLETON)
        }
      }
    }
    Try(Guice.createInjector(Stage.DEVELOPMENT, Modules.`override`(replayAdapter.productionModule).`with`(overrides)))
      .toEither.left
      .map(error =>
        ReplayError.Setup(s"the production wiring of '${replayAdapter.name}' cannot be built: ${error.getMessage}")
      )
  }

  // Walks the dependency graph of the new path before any run. A boundary without a fake stops the session here,
  // so a real client is never built and nothing can reach a real service.
  private def audit(injector: Injector): Either[ReplayError, Unit] = {
    val faked: Set[Class[_]] = replayAdapter.boundaryFakes.flatMap(fake => Seq(fake.boundary, fake.fake)).toSet
    val roots = engineWiring.roots(replayAdapter.taskPath).toList.map(root => Key.get(root): Key[_])
    // Guice finds a missing binding only when it is asked for the class. Ask now, not in the middle of a run.
    val unbuildable = roots.flatMap(root => Try(injector.getBinding(root)).failed.toOption.map(_.getMessage.trim))
    val unfaked = reach(injector = injector, pending = roots, seen = Set.empty)
      .map(_.getTypeLiteral.getRawType: Class[_])
      .filter(isBoundary)
      .diff(faked)
      .map(_.getName)
      .toVector
      .sorted
    if (unbuildable.nonEmpty)
      Left(
        ReplayError.Setup(
          s"the new path of '${replayAdapter.name}' cannot be built: ${unbuildable.distinct.mkString("; ")}"
        )
      )
    else if (unfaked.isEmpty) Right(())
    else Left(ReplayError.Setup(s"boundary without a fake: ${unfaked.mkString(", ")}. Add a fake to the adapter"))
  }

  private def isBoundary(candidate: Class[_]): Boolean =
    replaySettings.boundarySuffixes.exists(suffix => candidate.getSimpleName.endsWith(suffix))

  @tailrec
  private def reach(injector: Injector, pending: List[Key[_]], seen: Set[Key[_]]): Set[Key[_]] = pending match {
    case Nil => seen
    case key :: rest if seen.contains(key) => reach(injector = injector, pending = rest, seen = seen)
    case key :: rest =>
      reach(injector = injector, pending = dependenciesOf(injector = injector, key = key) ::: rest, seen = seen + key)
  }

  private def dependenciesOf(injector: Injector, key: Key[_]): List[Key[_]] =
    Try(injector.getBinding(key)).toOption match {
      case Some(binding: HasDependencies) => binding.getDependencies.asScala.toList.map(_.getKey: Key[_])
      case _ => Nil
    }
}

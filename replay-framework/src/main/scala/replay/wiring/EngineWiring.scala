package replay.wiring

import com.google.inject.Inject
import com.google.inject.Injector
import com.google.inject.Singleton
import replay.adapter.TaskPath
import replay.engine.TaskHandler
import replay.engine.TaskInputMapper
import replay.engine.TaskOutcome
import replay.engine.TaskOutputMapper
import replay.model.ReplayError
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

final case class TaskRun[S](
    outcome: String,
    attempts: Int,
    state: S
)

// The only class that touches the engine types. To move to the real engine, change this file and nothing else.
@Singleton
class EngineWiring @Inject() () {

  def checkTypes(path: TaskPath): Either[ReplayError, Unit] = {
    val problems = Vector(
      mustImplement(candidate = path.inputMapper, engineType = classOf[TaskInputMapper[_, _]]),
      mustImplement(candidate = path.handler, engineType = classOf[TaskHandler[Future, _, _]]),
      mustImplement(candidate = path.outputMapper, engineType = classOf[TaskOutputMapper[_, _]])
    ).flatten
    if (problems.isEmpty) Right(()) else Left(ReplayError.Setup(problems.mkString("; ")))
  }

  def roots(path: TaskPath): Vector[Class[_]] = Vector(path.inputMapper, path.handler, path.outputMapper)

  def runTask[S](injector: Injector, path: TaskPath, state: S)(implicit
      executionContext: ExecutionContext
  ): Future[TaskRun[S]] = {
    val inputMapper = injector.getInstance(path.inputMapper).asInstanceOf[TaskInputMapper[S, Any]]
    val handler = injector.getInstance(path.handler).asInstanceOf[TaskHandler[Future, Any, Any]]
    val outputMapper = injector.getInstance(path.outputMapper).asInstanceOf[TaskOutputMapper[S, Any]]

    def attempt(number: Int): Future[TaskRun[S]] =
      Future(handler.handle(inputMapper.toInput(state))).flatten.flatMap {
        case (TaskOutcome.Retry(_), _) if number <= path.maxRetries => attempt(number + 1)
        case (outcome, output) =>
          Future(
            TaskRun(
              outcome = outcome.getClass.getSimpleName,
              attempts = number,
              state = output.fold(state)(value => outputMapper.applyOutput(state, value))
            )
          )
      }

    attempt(1)
  }

  private def mustImplement(candidate: Class[_], engineType: Class[_]): Option[String] =
    if (engineType.isAssignableFrom(candidate)) None
    else Some(s"${candidate.getName} does not implement ${engineType.getSimpleName}")
}

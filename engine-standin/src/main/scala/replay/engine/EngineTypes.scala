package replay.engine

sealed trait TaskOutcome

object TaskOutcome {
  final case class Proceed(message: String) extends TaskOutcome
  final case class Retry(message: String) extends TaskOutcome
  final case class Fail(message: String) extends TaskOutcome
  final case class Stop(message: String) extends TaskOutcome
}

trait TaskInputMapper[S, I] {
  def toInput(state: S): I
}

trait TaskHandler[F[_], I, O] {
  def handle(input: I): F[(TaskOutcome, Option[O])]
}

trait TaskOutputMapper[S, O] {
  def applyOutput(state: S, output: O): S
}

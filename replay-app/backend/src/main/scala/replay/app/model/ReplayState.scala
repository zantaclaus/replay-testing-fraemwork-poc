package replay.app.model

// The life of a replay: queued, then pulling, then replaying, then done or failed.
// The name is what the database and the API hold.
sealed abstract class ReplayState(val name: String) {
  def ended: Boolean = this == ReplayState.Done || this == ReplayState.Failed

  def running: Boolean = this == ReplayState.Pulling || this == ReplayState.Replaying
}

object ReplayState {
  case object Queued extends ReplayState("queued")
  case object Pulling extends ReplayState("pulling")
  case object Replaying extends ReplayState("replaying")
  case object Done extends ReplayState("done")
  case object Failed extends ReplayState("failed")

  val all: Vector[ReplayState] = Vector(Queued, Pulling, Replaying, Done, Failed)

  def parse(name: String): Either[String, ReplayState] =
    all.find(_.name == name).toRight(s"unknown replay state '$name'")
}

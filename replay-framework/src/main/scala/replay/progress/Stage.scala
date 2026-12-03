package replay.progress

// The two stages of a session that report progress: the step name of their worker, and their words on the console.
sealed abstract class Stage(val step: String, val label: String, val noun: String)

object Stage {
  case object Pull extends Stage(step = "sync", label = "pulling", noun = "pull")
  case object Replay extends Stage(step = "replay", label = "replaying", noun = "replay")

  val all: Vector[Stage] = Vector(Pull, Replay)
}

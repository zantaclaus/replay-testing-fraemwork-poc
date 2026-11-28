package replay.recording

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.Json
import replay.config.ReplaySettings
import replay.model.CallName
import replay.model.RecordedCall

sealed trait CallMatch

object CallMatch {
  final case class Exact(index: Int) extends CallMatch
  final case class SameShape(index: Int) extends CallMatch
  case object NoMatch extends CallMatch
}

// R3: picks the recorded call that answers a call of the new path. It only ever looks at the current run.
@Singleton
class CallMatcher @Inject() (replaySettings: ReplaySettings) {

  def find(recorded: Vector[RecordedCall], used: Set[Int], name: CallName, request: Json): CallMatch = {
    val candidates = recorded.indices.filter(index => recorded(index).name == name).filterNot(used)
    candidates
      .find(index => sameRequest(recorded = recorded(index).request, actual = request))
      .map(CallMatch.Exact(_))
      .orElse(
        candidates
          .find(index => sameShape(recorded = recorded(index).request, actual = request))
          .map(CallMatch.SameShape(_))
      )
      .getOrElse(CallMatch.NoMatch)
  }

  // A value that was masked at the source cannot be compared, so it matches anything.
  private def sameRequest(recorded: Json, actual: Json): Boolean =
    if (recorded.asString.exists(replaySettings.maskTokens.contains)) true
    else
      (recorded.asObject, actual.asObject) match {
        case (Some(left), Some(right)) =>
          left.keys.toSet == right.keys.toSet && left.toIterable.forall { case (key, value) =>
            right(key).exists(other => sameRequest(recorded = value, actual = other))
          }
        case _ =>
          (recorded.asArray, actual.asArray) match {
            case (Some(left), Some(right)) =>
              left.size == right.size && left.zip(right).forall { case (value, other) =>
                sameRequest(recorded = value, actual = other)
              }
            case _ => recorded == actual
          }
      }

  private def sameShape(recorded: Json, actual: Json): Boolean =
    (recorded.asObject, actual.asObject) match {
      case (Some(left), Some(right)) =>
        left.keys.toSet == right.keys.toSet && left.toIterable.forall { case (key, value) =>
          right(key).exists(other => sameShape(recorded = value, actual = other))
        }
      case (None, None) => true
      case _ => false
    }
}

package replay.compare

import io.circe.Json
import replay.model.CallName
import replay.model.DifferenceKind
import replay.model.DifferenceScope

// A difference that still carries the raw values. Rules need them; reports never see them (S2).
final case class RawDifference(
    scope: DifferenceScope,
    call: Option[CallName],
    segments: Vector[String],
    kind: DifferenceKind,
    recorded: Option[Json],
    replayed: Option[Json]
) {

  def path: String = call match {
    case Some(name) if segments.isEmpty => name.label
    case Some(name) => s"${name.label}:${segments.mkString("/")}"
    case None => segments.mkString("/", "/", "")
  }

  // Array indexes become "*", so the same difference at another list position lands in the same group.
  def generalPath: String = copy(segments = segments.map(RawDifference.generalise)).path
}

object RawDifference {
  private def generalise(segment: String): String =
    if (segment.nonEmpty && segment.forall(_.isDigit)) "*" else segment
}

final case class JudgedDifference(
    difference: RawDifference,
    ruleId: Option[String]
)

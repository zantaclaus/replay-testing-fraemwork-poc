package replay.model

import io.circe.Decoder
import io.circe.Encoder

sealed abstract class DifferenceKind(val name: String)

object DifferenceKind {
  case object Changed extends DifferenceKind("changed")
  case object MissingInReplay extends DifferenceKind("missing")
  case object AddedInReplay extends DifferenceKind("added")
  case object MissingCall extends DifferenceKind("call missing")
  case object UnrecordedCall extends DifferenceKind("call unrecorded")
  case object OrderChanged extends DifferenceKind("order changed")

  val all: Vector[DifferenceKind] =
    Vector(Changed, MissingInReplay, AddedInReplay, MissingCall, UnrecordedCall, OrderChanged)

  def parse(name: String): Either[String, DifferenceKind] =
    all.find(_.name == name).toRight(s"unknown difference kind '$name'")

  implicit val encoder: Encoder[DifferenceKind] = Encoder.encodeString.contramap(_.name)
  implicit val decoder: Decoder[DifferenceKind] = Decoder.decodeString.emap(parse)
}

sealed abstract class DifferenceScope(val name: String)

object DifferenceScope {
  case object State extends DifferenceScope("state")
  case object Call extends DifferenceScope("call")

  def parse(name: String): Either[String, DifferenceScope] = name match {
    case State.name => Right(State)
    case Call.name => Right(Call)
    case other => Left(s"unknown difference scope '$other'")
  }

  implicit val encoder: Encoder[DifferenceScope] = Encoder.encodeString.contramap(_.name)
  implicit val decoder: Decoder[DifferenceScope] = Decoder.decodeString.emap(parse)
}

// One difference between the recording and the replay.
// `path` is "/a/b/0/c" for a state, and "dependency.method:request/a/b" (or just "dependency.method") for a call.
// `recorded` and `replayed` are already safe to print: a value for allowlisted paths, a type summary otherwise (S2).
final case class Difference(
    scope: DifferenceScope,
    path: String,
    kind: DifferenceKind,
    recorded: Option[String],
    replayed: Option[String],
    ruleId: Option[String]
) {
  def covered: Boolean = ruleId.isDefined
}

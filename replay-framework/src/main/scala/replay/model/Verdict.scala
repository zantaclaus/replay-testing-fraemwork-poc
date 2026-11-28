package replay.model

import io.circe.Decoder
import io.circe.Encoder

sealed abstract class Verdict(val name: String, val title: String)

object Verdict {
  case object Match extends Verdict(name = "match", title = "Match")
  case object ExpectedDifference extends Verdict(name = "expected", title = "Expected difference")
  case object Mismatch extends Verdict(name = "mismatch", title = "Mismatch")
  case object CouldntReplay extends Verdict(name = "couldnt", title = "Couldn't replay")

  val all: Vector[Verdict] = Vector(Match, ExpectedDifference, Mismatch, CouldntReplay)

  def parse(name: String): Either[String, Verdict] =
    all.find(_.name == name).toRight(s"unknown verdict '$name'")

  implicit val encoder: Encoder[Verdict] = Encoder.encodeString.contramap(_.name)
  implicit val decoder: Decoder[Verdict] = Decoder.decodeString.emap(parse)
}

sealed abstract class ReasonKind(val name: String)

object ReasonKind {
  case object None extends ReasonKind("none")
  case object OutOfScope extends ReasonKind("out of scope")
  case object MissingData extends ReasonKind("missing data")
  case object BadInput extends ReasonKind("bad input")
  case object Timeout extends ReasonKind("timeout")
  case object UnitFailed extends ReasonKind("unit failed")
  case object UnrecordedCall extends ReasonKind("unrecorded call")
  case object NewPathError extends ReasonKind("new-path error")
  case object Difference extends ReasonKind("difference")
  case object ApprovedRules extends ReasonKind("approved rules")

  val all: Vector[ReasonKind] = Vector(
    None,
    OutOfScope,
    MissingData,
    BadInput,
    Timeout,
    UnitFailed,
    UnrecordedCall,
    NewPathError,
    Difference,
    ApprovedRules
  )

  // Replay errors count towards the error share of the coverage verdict (R7). Out of scope and missing data do not.
  val replayErrors: Set[ReasonKind] = Set(BadInput, Timeout, UnitFailed)

  def parse(name: String): Either[String, ReasonKind] =
    all.find(_.name == name).toRight(s"unknown reason kind '$name'")

  implicit val encoder: Encoder[ReasonKind] = Encoder.encodeString.contramap(_.name)
  implicit val decoder: Decoder[ReasonKind] = Decoder.decodeString.emap(parse)
}

final case class Reason(
    kind: ReasonKind,
    detail: String
)

object Reason {
  val none: Reason = Reason(kind = ReasonKind.None, detail = "")
}

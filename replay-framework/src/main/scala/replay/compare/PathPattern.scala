package replay.compare

import replay.model.CallName
import replay.model.DifferenceScope

// "state:/a/*/b" or "call:dependency.method:request/a/b". "*" is one key or index, "**" is any depth.
// A pattern covers a path when it matches the start of it, so "state:/history" covers everything below /history.
final case class PathPattern(
    scope: DifferenceScope,
    call: Option[CallName],
    segments: Vector[String]
) {

  def covers(difference: RawDifference): Boolean =
    scope == difference.scope && call == difference.call &&
      PathPattern.startsWith(path = difference.segments.toList, pattern = segments.toList)
}

object PathPattern {
  private val One = "*"
  private val Many = "**"
  private val CallParts = Set("request", "response")

  def parse(text: String): Either[String, PathPattern] = text.split(":", 2).toList match {
    case "state" :: path :: Nil => parseState(path).flatMap(refuseTooWide(text, _))
    case "call" :: rest :: Nil => parseCall(rest).flatMap(refuseTooWide(text, _))
    case _ => Left(s"pattern '$text' must start with 'state:' or 'call:'")
  }

  private def parseState(path: String): Either[String, PathPattern] =
    if (path.startsWith("/"))
      Right(PathPattern(scope = DifferenceScope.State, call = None, segments = split(path)))
    else Left(s"state path '$path' must start with '/'")

  private def parseCall(rest: String): Either[String, PathPattern] = rest.split(":", 2).toList match {
    case label :: path :: Nil =>
      label.split("\\.", 2).toList match {
        case dependency :: method :: Nil if dependency.nonEmpty && method.nonEmpty =>
          Right(
            PathPattern(
              scope = DifferenceScope.Call,
              call = Some(CallName(dependency = dependency, method = method)),
              segments = split(path)
            )
          )
        case _ => Left(s"call '$label' must be 'dependency.method'")
      }
    case _ => Left(s"call pattern '$rest' must be 'dependency.method:request/...' or 'dependency.method:response/...'")
  }

  // R5: a rule may never hide a whole state or a whole call.
  private def refuseTooWide(text: String, pattern: PathPattern): Either[String, PathPattern] = {
    val inside = pattern.scope match {
      case DifferenceScope.State => pattern.segments
      case DifferenceScope.Call => pattern.segments.drop(1)
    }
    val namesAPart = pattern.scope == DifferenceScope.State || pattern.segments.headOption.exists(CallParts.contains)
    if (namesAPart && inside.exists(isLiteral)) Right(pattern)
    else Left(s"pattern '$text' is too wide: it would hide a whole state or a whole call")
  }

  private def isLiteral(segment: String): Boolean = segment != One && segment != Many

  private def split(path: String): Vector[String] = path.split("/").toVector.filter(_.nonEmpty)

  private def startsWith(path: List[String], pattern: List[String]): Boolean = pattern match {
    case Nil => true
    case Many :: rest => path.tails.exists(tail => startsWith(path = tail, pattern = rest))
    case head :: rest =>
      path match {
        case segment :: remaining if head == One || head == segment => startsWith(path = remaining, pattern = rest)
        case _ => false
      }
  }
}

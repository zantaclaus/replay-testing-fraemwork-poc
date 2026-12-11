package replay.app.npm

// A version of Node: three numbers, like 22.23.5.
final case class NodeVersion(major: Int, minor: Int, patch: Int) {

  def isOlderThan(other: NodeVersion): Boolean =
    Ordering[(Int, Int, Int)].lt((major, minor, patch), (other.major, other.minor, other.patch))

  override def toString: String = s"$major.$minor.$patch"
}

object NodeVersion {

  // v22.23.5, and what may follow the numbers, like -nightly20261203.
  private val Printed = """v?(\d+)\.(\d+)\.(\d+)(?:[^\d.].*)?""".r

  // >=22.22.0, >=22.22 or >=22.
  private val AtLeast = """>=\s*v?(\d+)(?:\.(\d+))?(?:\.(\d+))?""".r

  // The version in what `node --version` printed. A tool that stands in for Node can print lines of its own first.
  def printed(text: String): Option[NodeVersion] =
    text.linesIterator.map(_.trim).collectFirst { case Printed(major, minor, patch) => of(major, minor, patch) }.flatten

  // The oldest version of a range like >=22.22.0. A number that is left out is 0. None: the range has another form.
  def oldestOf(range: String): Option[NodeVersion] =
    range.trim match {
      case AtLeast(major, minor, patch) => of(major, Option(minor).getOrElse("0"), Option(patch).getOrElse("0"))
      case _ => None
    }

  private def of(major: String, minor: String, patch: String): Option[NodeVersion] =
    for {
      first <- major.toIntOption
      second <- minor.toIntOption
      third <- patch.toIntOption
    } yield NodeVersion(major = first, minor = second, patch = third)
}

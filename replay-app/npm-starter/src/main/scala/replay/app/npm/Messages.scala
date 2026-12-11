package replay.app.npm

// What the user reads when npm cannot do its work: what is wrong, and what to do, in plain words.
object Messages {

  private val Download = "https://nodejs.org"

  def nodeDidNotStart(oldest: Option[NodeVersion], reason: String): String =
    s"""|The pages of the Replay App are built with Node, and this build could not start `node`.
        |
        |  1. Install ${wanted(oldest)} from $Download
        |     With a version manager, for example:  ${withVersionManager(oldest)}
        |  2. Check it:  node -v
        |     If no version shows, open a new terminal and check again.
        |  3. Run the same command again.
        |
        |Is Node installed already? Then run `node -v` once in this terminal, and run the same command again.
        |Some shells load Node only when `node` is first typed.
        |
        |Only the pages need Node. `./gradlew build` works without it.
        |What the system said: $reason""".stripMargin

  def nodeTooOld(needed: NodeVersion, found: NodeVersion): String =
    s"""|The pages of the Replay App need Node $needed or newer. This build found Node $found.
        |
        |  1. Install ${wanted(Some(needed))} from $Download
        |     With a version manager, for example:  ${withVersionManager(Some(needed))}
        |  2. Check it:  node -v
        |     If it still shows $found, open a new terminal and check again.
        |  3. Run the same command again.""".stripMargin

  def npmDidNotStart(reason: String): String =
    s"""|Node is there, but this build could not start `npm`. npm comes with Node.
        |
        |  1. Check it:  npm -v
        |  2. If no version shows, install Node again from $Download
        |  3. Run the same command again.
        |
        |What the system said: $reason""".stripMargin

  def npmFailed(arguments: Vector[String], exitCode: Int): String =
    s"`npm ${arguments.mkString(" ")}` ended with exit code $exitCode. The lines above say what went wrong."

  def rangeNotUnderstood(range: String): String =
    s"""Note: package.json asks for Node "$range". The check before npm reads a range like ">=22.22.0" only, """ +
      "so it did not check the version of Node."

  private def wanted(oldest: Option[NodeVersion]): String =
    oldest.fold("Node")(version => s"Node $version or newer")

  private def withVersionManager(oldest: Option[NodeVersion]): String =
    oldest.fold("nvm install --lts")(version => s"nvm install ${version.major}")
}

package replay.app.npm

import io.circe.parser
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import scala.concurrent.duration.DurationInt
import scala.concurrent.duration.FiniteDuration
import scala.util.Try

// Starts npm for the pages of the Replay App. The build calls it for `npm ci`, `npm run build` and `npm test`,
// with the folder of the pages as its working folder.
//
// It runs in a JVM of its own, for two reasons:
//
//   - It finds Node on the PATH of the terminal. Gradle itself looks for a program on the PATH that its daemon was
//     started with, so a daemon from before Node was installed does not find npm.
//   - Before npm starts, it checks that Node is there and new enough. A computer without Node gets a plain message,
//     and not "A problem occurred starting process 'command 'npm''".
object NpmMain {

  def main(arguments: Array[String]): Unit = {
    val starter = new NpmStarter(programs = SystemPrograms, messages = System.err, onWindows = SystemPrograms.onWindows)
    sys.exit(starter.start(arguments = arguments.toVector, folder = Paths.get("").toAbsolutePath))
  }
}

final class NpmStarter(programs: Programs, messages: PrintStream, onWindows: Boolean) {

  // Windows knows npm as a script with this name.
  private val npm = if (onWindows) "npm.cmd" else "npm"

  // Runs `npm <arguments>` in the folder of the pages. Returns the exit code of npm, or NotStarted with a message.
  def start(arguments: Vector[String], folder: Path): Int =
    nodeProblem(oldestNode(folder.resolve("package.json"))) match {
      case Some(problem) =>
        messages.println(problem)
        NpmStarter.NotStarted
      case None =>
        programs.run(command = npm +: arguments, folder = folder) match {
          case Left(reason) =>
            messages.println(Messages.npmDidNotStart(reason))
            NpmStarter.NotStarted
          case Right(0) => 0
          case Right(exitCode) =>
            messages.println(Messages.npmFailed(arguments = arguments, exitCode = exitCode))
            exitCode
        }
    }

  // What is wrong with the Node of this computer. None: npm can start.
  private def nodeProblem(oldest: Option[NodeVersion]): Option[String] =
    programs.printed(command = Vector("node", "--version"), limit = NpmStarter.NodeAnswerLimit) match {
      case Left(reason) => Some(Messages.nodeDidNotStart(oldest = oldest, reason = reason))
      case Right(text) =>
        for {
          needed <- oldest
          found <- NodeVersion.printed(text)
          if found.isOlderThan(needed)
        } yield Messages.nodeTooOld(needed = needed, found = found)
    }

  // The oldest Node that the pages work with. None: no version is checked.
  private def oldestNode(packageJson: Path): Option[NodeVersion] =
    nodeRange(packageJson).flatMap { range =>
      val oldest = NodeVersion.oldestOf(range)
      if (oldest.isEmpty) messages.println(Messages.rangeNotUnderstood(range))
      oldest
    }

  // What package.json has under engines.node, like ">=22.22.0". None: it names no version of Node.
  private def nodeRange(packageJson: Path): Option[String] =
    for {
      text <- Try(Files.readString(packageJson)).toOption
      json <- parser.parse(text).toOption
      range <- json.hcursor.downField("engines").get[String]("node").toOption
    } yield range
}

object NpmStarter {

  // The exit code when npm was not started.
  val NotStarted = 2

  // Node prints its version at once. A tool that stands in for Node can take longer, for example when it loads Node
  // first. After this time the version is not checked, and npm starts.
  val NodeAnswerLimit: FiniteDuration = 60.seconds
}

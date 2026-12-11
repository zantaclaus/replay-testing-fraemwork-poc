package replay.app.npm

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scala.concurrent.duration.DurationInt
import scala.concurrent.duration.FiniteDuration

// No spec here needs Node: the programs of the computer are written by hand.
class NpmStarterSpec extends AnyWordSpec with Matchers {

  import NpmStarterSpec._

  private def start(
      packageJson: Option[String] = Some(AsksForNode22),
      node: Either[String, String] = Right("v22.22.0\n"),
      npm: Either[String, Int] = Right(0),
      arguments: Vector[String] = Vector("ci"),
      onWindows: Boolean = false
  ): Outcome = {
    val folder = Files.createTempDirectory("npm-starter-spec")
    try {
      packageJson.foreach(text => Files.writeString(folder.resolve("package.json"), text))
      val programs = new FakePrograms(node = node, npm = npm)
      val written = new ByteArrayOutputStream()
      val messages = new PrintStream(written, true, StandardCharsets.UTF_8)
      val exitCode = new NpmStarter(programs = programs, messages = messages, onWindows = onWindows)
        .start(arguments = arguments, folder = folder)
      Outcome(
        exitCode = exitCode,
        messages = written.toString(StandardCharsets.UTF_8),
        programs = programs,
        folder = folder
      )
    } finally {
      Files.deleteIfExists(folder.resolve("package.json"))
      Files.deleteIfExists(folder)
      ()
    }
  }

  "The npm starter" should {
    "start npm with its arguments in the folder of the pages, and say nothing when all is well" in {
      val outcome = start(arguments = Vector("run", "build"))

      outcome.programs.started shouldBe Vector((Vector("npm", "run", "build"), outcome.folder))
      outcome.exitCode shouldBe 0
      outcome.messages shouldBe ""
    }

    "ask Node for its version before npm starts, and wait a minute at most" in {
      start().programs.asked shouldBe Vector((Vector("node", "--version"), 60.seconds))
    }

    "start npm.cmd on Windows" in {
      start(arguments = Vector("test"), onWindows = true).programs.started.map(_._1) shouldBe
        Vector(Vector("npm.cmd", "test"))
    }

    "accept the oldest Node that package.json allows, and every newer one" in {
      Vector("v22.22.0", "v22.22.1", "v22.23.5", "v23.0.0", "v100.0.0").foreach { version =>
        withClue(version) {
          val outcome = start(node = Right(version + "\n"))

          outcome.npmStarted shouldBe true
          outcome.messages shouldBe ""
        }
      }
    }

    "not start npm when Node is too old, and name both versions" in {
      Vector("v22.21.9", "v21.99.99", "v18.19.1", "v9.99.99").foreach { version =>
        withClue(version) {
          val outcome = start(node = Right(version + "\n"))

          outcome.npmStarted shouldBe false
          outcome.exitCode shouldBe NpmStarter.NotStarted
          outcome.messages should include(
            s"The pages of the Replay App need Node 22.22.0 or newer. This build found Node ${version.drop(1)}."
          )
          outcome.messages should include("1. Install Node 22.22.0 or newer from https://nodejs.org")
          outcome.messages should include("nvm install 22")
          outcome.messages should include(s"If it still shows ${version.drop(1)}, open a new terminal and check again.")
        }
      }
    }

    "take the oldest version from package.json, and its first number for a version manager" in {
      val outcome = start(packageJson = Some("""{"engines": {"node": ">=20.19.4"}}"""), node = Right("v20.19.3\n"))

      outcome.npmStarted shouldBe false
      outcome.messages should include("The pages of the Replay App need Node 20.19.4 or newer.")
      outcome.messages should include("With a version manager, for example:  nvm install 20\n")
    }

    "not start npm when Node did not start, and say what to do" in {
      val outcome = start(node = Left("""Cannot run program "node": error=2, No such file or directory"""))

      outcome.npmStarted shouldBe false
      outcome.exitCode shouldBe NpmStarter.NotStarted
      outcome.messages should include(
        "The pages of the Replay App are built with Node, and this build could not start `node`."
      )
      outcome.messages should include("1. Install Node 22.22.0 or newer from https://nodejs.org")
      outcome.messages should include("nvm install 22")
      outcome.messages should include("2. Check it:  node -v")
      outcome.messages should include("3. Run the same command again.")
      outcome.messages should include("Only the pages need Node. `./gradlew build` works without it.")
      outcome.messages should include(
        """What the system said: Cannot run program "node": error=2, No such file or directory"""
      )
    }

    "return the exit code of npm, and name the command that failed" in {
      val outcome = start(npm = Right(3), arguments = Vector("run", "build"))

      outcome.exitCode shouldBe 3
      outcome.messages.trim shouldBe "`npm run build` ended with exit code 3. The lines above say what went wrong."
    }

    "say what to do when npm did not start" in {
      val outcome = start(npm = Left("""Cannot run program "npm": error=2, No such file or directory"""))

      outcome.exitCode shouldBe NpmStarter.NotStarted
      outcome.messages should include("Node is there, but this build could not start `npm`. npm comes with Node.")
      outcome.messages should include("1. Check it:  npm -v")
      outcome.messages should include(
        """What the system said: Cannot run program "npm": error=2, No such file or directory"""
      )
    }

    "check no version when package.json names none" in {
      val withoutVersion = Vector(
        Some("""{"name": "pages"}"""),
        Some("""{"name": "pages", "engines": {"npm": ">=10"}}"""),
        Some("this is not JSON"),
        None
      )
      withoutVersion.foreach { packageJson =>
        withClue(packageJson) {
          val outcome = start(packageJson = packageJson, node = Right("v0.10.48\n"))

          outcome.npmStarted shouldBe true
          outcome.messages shouldBe ""
        }
      }
    }

    "say that Node is missing also when package.json names no version" in {
      val outcome = start(packageJson = Some("""{"name": "pages"}"""), node = Left("not found"))

      outcome.npmStarted shouldBe false
      outcome.messages should include("1. Install Node from https://nodejs.org")
      outcome.messages should include("nvm install --lts")
      outcome.messages should not include "or newer"
    }

    "say so when it does not understand the range of package.json, and start npm" in {
      val outcome =
        start(packageJson = Some("""{"engines": {"node": "^22.22.0 || >=24.0.0"}}"""), node = Right("v18.19.1\n"))

      outcome.npmStarted shouldBe true
      outcome.exitCode shouldBe 0
      outcome.messages should include("""Note: package.json asks for Node "^22.22.0 || >=24.0.0".""")
      outcome.messages should include("so it did not check the version of Node.")
    }

    "start npm when Node printed no version" in {
      val outcome = start(node = Right("something else\n"))

      outcome.npmStarted shouldBe true
      outcome.messages shouldBe ""
    }
  }
}

object NpmStarterSpec {

  private val AsksForNode22 = """{"name": "pages", "engines": {"node": ">=22.22.0"}}"""

  // Gives what a spec sets, and keeps what was asked and what was started.
  private final class FakePrograms(node: Either[String, String], npm: Either[String, Int]) extends Programs {
    var asked: Vector[(Vector[String], FiniteDuration)] = Vector.empty
    var started: Vector[(Vector[String], Path)] = Vector.empty

    override def printed(command: Vector[String], limit: FiniteDuration): Either[String, String] = {
      asked :+= ((command, limit))
      node
    }

    override def run(command: Vector[String], folder: Path): Either[String, Int] = {
      started :+= ((command, folder))
      npm
    }
  }

  // What a start left behind.
  private final case class Outcome(exitCode: Int, messages: String, programs: FakePrograms, folder: Path) {
    def npmStarted: Boolean = programs.started.nonEmpty
  }
}

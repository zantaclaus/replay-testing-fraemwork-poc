package replay.precheck

import java.nio.file.Files
import java.nio.file.Path
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scala.util.Try

class GitWorkTreesSpec extends AnyWordSpec with Matchers {

  private val gitWorkTrees = new GitWorkTrees

  // A real work tree that ignores its build folders, as the Gradle project of an agent does.
  private def workTree(): Path = {
    val folder = Files.createTempDirectory("replay-git-spec")
    val started = Try(new ProcessBuilder("git", "init", "-q", folder.toString).inheritIO().start().waitFor())
    if (started.toOption.contains(0)) {
      Files.writeString(folder.resolve(".gitignore"), "build/\n")
      folder
    } else cancel("git is not installed on this machine")
  }

  "GitWorkTrees" should {
    "find the work tree that holds a folder, also when the folder does not exist yet" in {
      val tree = workTree()

      gitWorkTrees.enclosing(tree.resolve("agent/build/reports/replay")) shouldBe Some(tree)
      gitWorkTrees.enclosing(tree) shouldBe Some(tree)
    }

    "find no work tree for a folder outside any repository" in {
      gitWorkTrees.enclosing(Files.createTempDirectory("replay-git-spec-outside").resolve("reports")) shouldBe None
    }

    "tell a folder that git ignores from one that would be committed" in {
      val tree = workTree()

      gitWorkTrees.ignores(workTree = tree, folder = tree.resolve("agent/build/reports/replay")) shouldBe Right(true)
      gitWorkTrees.ignores(workTree = tree, folder = tree.resolve("agent/docs/reports")) shouldBe Right(false)
    }

    "say that git could not answer, instead of guessing" in {
      val noTree = Files.createTempDirectory("replay-git-spec-no-tree")

      gitWorkTrees.ignores(workTree = noTree, folder = noTree.resolve("reports")) shouldBe Left(
        "git check-ignore ended with exit code 128"
      )
    }
  }
}

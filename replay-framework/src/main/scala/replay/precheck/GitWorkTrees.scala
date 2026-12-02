package replay.precheck

import com.google.inject.Inject
import com.google.inject.Singleton
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import scala.util.Try

// S1: tells whether a folder could end up in a repository.
@Singleton
class GitWorkTrees @Inject() () {

  private val TimeoutSeconds = 10L
  private val Ignored = 0
  private val NotIgnored = 1
  private val TimedOut = -1

  // The git work tree that holds `folder`, when there is one.
  def enclosing(folder: Path): Option[Path] =
    Iterator
      .unfold(Option(folder.toAbsolutePath.normalize))(_.map(directory => directory -> Option(directory.getParent)))
      .find(directory => Files.exists(directory.resolve(".git")))

  // Asks git itself, because only git knows every ignore file that applies to a folder.
  def ignores(workTree: Path, folder: Path): Either[String, Boolean] =
    Try {
      // A path relative to the work tree: git refuses an absolute path that reaches the tree through a link.
      val relative = workTree.toAbsolutePath.normalize.relativize(folder.toAbsolutePath.normalize).toString
      val process = new ProcessBuilder("git", "-C", workTree.toString, "check-ignore", "-q", relative)
        .redirectErrorStream(true)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .start()
      if (process.waitFor(TimeoutSeconds, TimeUnit.SECONDS)) process.exitValue()
      else {
        process.destroyForcibly()
        TimedOut
      }
    }.toEither.left
      .map(error => s"git cannot be started ($error)")
      .flatMap {
        case Ignored => Right(true)
        case NotIgnored => Right(false)
        case TimedOut => Left(s"git did not answer within $TimeoutSeconds seconds")
        case other => Left(s"git check-ignore ended with exit code $other")
      }
}

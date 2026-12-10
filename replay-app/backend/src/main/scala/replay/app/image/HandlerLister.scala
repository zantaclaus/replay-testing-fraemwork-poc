package replay.app.image

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import replay.app.model.ImageRef
import replay.app.run.ChildCommand
import replay.app.run.ChildJvm
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters._
import scala.util.Using

// Finds the task handlers that an image can replay: the adapters on its jars. Nobody keeps a list by hand.
// The adapters are loaded in a JVM of its own, and the answer is kept for as long as the App runs.
final class HandlerLister(
    imageCatalog: ImageCatalog,
    childJvm: ChildJvm,
    runtimeLib: Path,
    workDirectory: Path
) {

  import HandlerLister._

  private val known = new ConcurrentHashMap[String, Vector[String]]()

  def handlers(ref: ImageRef): Either[String, Vector[String]] =
    Option(known.get(ref.digest)).map(Right(_)).getOrElse {
      for {
        files <- imageCatalog.files(ref)
        lines <- childJvm.capture(
          command = ChildCommand(
            mainClass = ListerMain,
            classpath = runtimeJars(runtimeLib) ++ files.jars,
            arguments = Vector.empty,
            workDirectory = workDirectory,
            heapMb = ListerHeapMb
          ),
          limit = 60.seconds
        )
      } yield {
        // A name becomes the argument of a process and a folder name, so only plain names are taken.
        val names = lines.collect { case line if line.startsWith(LinePrefix) => line.stripPrefix(LinePrefix).trim }
          .filter(NamePattern.matches(_)).distinct.sorted
        known.put(ref.digest, names)
        names
      }
    }
}

object HandlerLister {
  // The names of replay-app/adapter-lister. It prints one line for each adapter.
  private val ListerMain = "replay.app.lister.ListAdaptersMain"
  private val LinePrefix = "adapter "
  private val ListerHeapMb = 256

  val NamePattern = "[A-Za-z0-9][A-Za-z0-9._-]{0,100}".r

  // The jars of the framework, in the order of their names.
  def runtimeJars(runtimeLib: Path): Vector[Path] =
    if (Files.isDirectory(runtimeLib))
      Using.resource(Files.list(runtimeLib))(_.iterator().asScala.toVector)
        .filter(_.getFileName.toString.endsWith(".jar")).sortBy(_.getFileName.toString)
    else Vector.empty
}

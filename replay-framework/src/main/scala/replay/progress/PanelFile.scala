package replay.progress

import com.google.inject.Inject
import com.google.inject.Singleton
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import replay.store.DataLayout
import scala.jdk.CollectionConverters.IteratorHasAsScala
import scala.jdk.CollectionConverters.ListHasAsScala
import scala.util.Try
import scala.util.Using

// The screen of a session as the viewer finds it, with the time the session wrote it.
final case class PanelRead(
    session: String,
    screen: Vector[String],
    writtenAtMs: Long
)

// R16, the panel on disk: the scheduler writes the screen of its session, and the viewer reads it.
// The file is plain text, so every tool that shows a file can show it too.
@Singleton
class PanelFile @Inject() (dataLayout: DataLayout) {

  // The file is replaced in one step, as a progress file is: the viewer never reads half a screen.
  // R12: a screen that cannot be written is skipped, and the session goes on.
  def write(session: String, screen: Vector[String]): Unit = {
    val file = dataLayout.panelFile(session)
    Try {
      Files.createDirectories(file.getParent)
      val fresh = file.resolveSibling(file.getFileName.toString + PanelFile.FreshSuffix)
      Files.writeString(fresh, screen.mkString("", "\n", "\n"), StandardCharsets.UTF_8)
      Files.move(fresh, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
    ()
  }

  // No file and a file that cannot be read both count as "no screen".
  def read(session: String): Option[PanelRead] = {
    val file = dataLayout.panelFile(session)
    Try(
      PanelRead(
        session = session,
        screen = Files.readAllLines(file, StandardCharsets.UTF_8).asScala.toVector,
        writtenAtMs = Files.getLastModifiedTime(file).toMillis
      )
    ).toOption
  }

  // The session whose screen was written last, of all sessions under the data root.
  def newest(): Option[String] = {
    val files = Using(Files.list(dataLayout.sessionsRoot)) { sessions =>
      sessions.iterator().asScala.map(_.resolve(DataLayout.PanelFile)).filter(Files.isRegularFile(_)).toVector
    }.getOrElse(Vector.empty[Path])
    files.flatMap(file => Try(Files.getLastModifiedTime(file).toMillis -> file).toOption)
      .maxByOption { case (writtenAtMs, _) => writtenAtMs }
      .map { case (_, file) => file.getParent.getFileName.toString }
  }
}

object PanelFile {
  private val FreshSuffix = ".new"
}

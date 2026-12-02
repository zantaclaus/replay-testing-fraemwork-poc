package replay.store

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.syntax.EncoderOps
import java.io.BufferedOutputStream
import java.io.BufferedWriter
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import replay.adapter.ReplayAdapter
import replay.model.HourId
import replay.model.ReplayError
import scala.jdk.CollectionConverters.IteratorHasAsScala
import scala.util.Try
import scala.util.Using

final case class SyncStats(
    rawBytes: Long,
    queries: Long,
    syncMs: Long
)

// Writes one pack: the runs file, the index, and last of all the manifest. A sync worker handles one hour,
// so there is one open pack per JVM.
@Singleton
class PackWriter @Inject() (dataLayout: DataLayout, replayAdapter: ReplayAdapter) {

  private final class OpenPack(val hour: HourId, val staging: Path, val target: Path) {
    val runs: OutputStream =
      new BufferedOutputStream(Files.newOutputStream(staging.resolve(DataLayout.RunsFile)), 1 << 20)
    val index: BufferedWriter = Files.newBufferedWriter(staging.resolve(DataLayout.IndexFile), StandardCharsets.UTF_8)
    var offset: Long = 0L
    var count: Long = 0L
  }

  private var open: Option[OpenPack] = None

  // The pack is built in staging and moved to `target` in one step when it is complete.
  def start(hour: HourId, session: String, target: Path): Either[ReplayError, Unit] = io("open the pack") {
    // A pack that is still open was never finished. It is given up, so that nothing of it stays behind.
    abort()
    val staging = dataLayout.stagingDirectory(session = session, hour = hour)
    PackWriter.deleteTree(staging)
    Files.createDirectories(staging)
    open = Some(new OpenPack(hour = hour, staging = staging, target = target))
  }

  def append(runId: String, line: Array[Byte]): Either[ReplayError, Unit] = open match {
    case None => Left(ReplayError.Fatal("no pack is open"))
    case Some(pack) =>
      io("write the pack") {
        pack.runs.write(line)
        pack.index.write(s"$runId\t${pack.offset}\t${line.length}\n")
        pack.offset += line.length
        pack.count += 1
      }
  }

  def finish(stats: SyncStats): Either[ReplayError, PackManifest] = open match {
    case None => Left(ReplayError.Fatal("no pack is open"))
    case Some(pack) =>
      io("finish the pack") {
        pack.runs.close()
        pack.index.close()
        val manifest = PackManifest(
          schemaVersion = PackManifest.SchemaVersion,
          agent = replayAdapter.name,
          hour = pack.hour.key,
          runs = pack.count,
          rawBytes = stats.rawBytes,
          packBytes = pack.offset,
          queries = stats.queries,
          syncMs = stats.syncMs,
          createdAt = Instant.now().toString
        )
        Files.writeString(pack.staging.resolve(DataLayout.ManifestFile), manifest.asJson.spaces2)
        Files.createDirectories(pack.target.getParent)
        // A pack that is already there is put aside, not deleted: when the new pack cannot be moved in,
        // the old one goes back to its place.
        val aside = pack.target.resolveSibling(s"${pack.target.getFileName}${PackWriter.ReplacedSuffix}")
        PackWriter.deleteTree(aside)
        val old = Some(pack.target).filter(Files.exists(_)).map(Files.move(_, aside, StandardCopyOption.ATOMIC_MOVE))
        val moved = Try(Files.move(pack.staging, pack.target, StandardCopyOption.ATOMIC_MOVE))
        if (moved.isFailure) old.foreach(Files.move(_, pack.target, StandardCopyOption.ATOMIC_MOVE))
        moved.get
        old.foreach(PackWriter.deleteTree)
        open = None
        manifest
      }
  }

  // R15: half-built data is removed whatever happened. Safe to call at any time, also from a shutdown hook.
  def abort(): Unit = open.foreach { pack =>
    Try(pack.runs.close())
    Try(pack.index.close())
    PackWriter.deleteTree(pack.staging)
    open = None
  }

  private def io[A](action: String)(body: => A): Either[ReplayError, A] =
    Try(body).toEither.left.map(error => ReplayError.Io(s"cannot $action: $error"))
}

object PackWriter {
  private val ReplacedSuffix = ".replaced"

  def deleteTree(root: Path): Unit =
    if (Files.exists(root))
      // Deepest paths first, so that a folder is empty when its turn comes.
      Using.resource(Files.walk(root))(_.iterator().asScala.toVector).reverseIterator.foreach(Files.deleteIfExists(_))
}

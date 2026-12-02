package replay.store

import com.google.inject.Inject
import com.google.inject.Singleton
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import replay.config.ReplaySettings
import replay.model.HourId
import scala.jdk.CollectionConverters._
import scala.util.Try
import scala.util.Using

final case class Cleaned(
    sessions: Int,
    packs: Int,
    stagingFolders: Int,
    bytes: Long
) {
  def plus(other: Cleaned): Cleaned = Cleaned(
    sessions = sessions + other.sessions,
    packs = packs + other.packs,
    stagingFolders = stagingFolders + other.stagingFolders,
    bytes = bytes + other.bytes
  )
}

object Cleaned {
  val nothing: Cleaned = Cleaned(sessions = 0, packs = 0, stagingFolders = 0, bytes = 0L)
}

// R15 and N4: keeps the data root small. Old sessions with their reports, packs nobody used for days and
// half-built packs of a dead process are removed whenever a command starts. Packs are evicted, oldest hour first,
// when the store would outgrow its cap.
@Singleton
class Janitor @Inject() (replaySettings: ReplaySettings, dataLayout: DataLayout) {

  private val MillisPerDay = 24L * 60 * 60 * 1000
  // A staging folder without an owner may belong to a command that is starting right now.
  private val StagingGraceMillis = 10L * 60 * 1000

  def sweep(): Cleaned = {
    val now = System.currentTimeMillis()
    val oldSessions = children(dataLayout.sessionsRoot).filter { session =>
      now - modified(session) > replaySettings.cleanupSessionDays * MillisPerDay
    }
    // The sessions of all agents share one data root, and every agent module has its own report folder.
    // So a report is judged by its own age, not by the session it belongs to.
    val oldReports = reports.filter { report =>
      now - modified(report.resolve(DataLayout.ReportFile)) > replaySettings.cleanupSessionDays * MillisPerDay
    }
    val unusedPacks = packs.filter { pack =>
      now - modified(pack.resolve(DataLayout.ManifestFile)) > replaySettings.cleanupPackDays * MillisPerDay
    }
    val deadStaging = children(dataLayout.stagingRoot).filter { staging =>
      val owner = Try(Files.readString(staging.resolve(Janitor.OwnerFile)).trim.toLong).toOption
      val alive = owner.exists(pid => ProcessHandle.of(pid).map[Boolean](_.isAlive).orElse(false))
      if (alive) false else now - modified(staging) > StagingGraceMillis
    }
    Cleaned(
      sessions = oldSessions.size,
      packs = unusedPacks.size,
      stagingFolders = deadStaging.size,
      bytes = (oldSessions ++ oldReports ++ unusedPacks ++ deadStaging).map(delete).sum
    )
  }

  // Frees at least `bytes` in the store by deleting packs outside `keep`, oldest hour first. Returns what it freed.
  def makeRoom(bytes: Long, keep: Set[HourId]): Cleaned =
    packs
      .flatMap(pack => hourOf(pack).filterNot(keep).map(hour => hour -> pack))
      .sortBy(_._1)
      .foldLeft(Cleaned.nothing) { case (freed, (_, pack)) =>
        if (freed.bytes >= bytes) freed
        else freed.plus(Cleaned(sessions = 0, packs = 1, stagingFolders = 0, bytes = delete(pack)))
      }

  def storeBytes: Long = packs.map(sizeOf).sum

  // What makeRoom could free at most: the packs of hours outside `keep`.
  def evictableBytes(keep: Set[HourId]): Long =
    packs.filter(pack => hourOf(pack).filterNot(keep).isDefined).map(sizeOf).sum

  // A pack that is replayed is in use. Its manifest carries the time of the last use.
  def markUsed(pack: Path): Unit = {
    Try(Files.setLastModifiedTime(
      pack.resolve(DataLayout.ManifestFile),
      FileTime.fromMillis(System.currentTimeMillis())
    ))
    ()
  }

  // The staging folder of a session belongs to this process until it ends.
  def claimStaging(session: String): Unit = {
    Try {
      val staging = dataLayout.stagingRoot.resolve(session)
      Files.createDirectories(staging)
      Files.writeString(staging.resolve(Janitor.OwnerFile), ProcessHandle.current().pid().toString)
    }
    ()
  }

  def releaseStaging(session: String): Unit = PackWriter.deleteTree(dataLayout.stagingRoot.resolve(session))

  // A session goes together with its report.
  def deleteSession(session: String): Cleaned = {
    val results = dataLayout.sessionDirectory(session)
    if (Files.isDirectory(results))
      Cleaned(
        sessions = 1,
        packs = 0,
        stagingFolders = 0,
        bytes = Vector(results, dataLayout.reportDirectory(session)).map(delete).sum
      )
    else Cleaned.nothing
  }

  def deleteSessions(): Cleaned = {
    val sessions = children(dataLayout.sessionsRoot)
    Cleaned(sessions = sessions.size, packs = 0, stagingFolders = 0, bytes = (sessions ++ reports).map(delete).sum)
  }

  def deleteStore(): Cleaned = {
    val stored = packs
    val staging = children(dataLayout.stagingRoot)
    Cleaned(
      sessions = 0,
      packs = stored.size,
      stagingFolders = staging.size,
      bytes = (stored ++ staging).map(delete).sum
    )
  }

  private def packs: Vector[Path] =
    Using(Files.walk(dataLayout.storeRoot)) { walk =>
      walk.iterator().asScala.filter(_.getFileName.toString == DataLayout.ManifestFile).map(_.getParent).toVector
    }.getOrElse(Vector.empty)

  // Only a folder that holds a report is a report. The report folder is next to code, so anything else is not ours.
  private def reports: Vector[Path] =
    children(dataLayout.reportRoot).filter(folder => Files.isRegularFile(folder.resolve(DataLayout.ReportFile)))

  private def hourOf(pack: Path): Option[HourId] =
    HourId.parse(pack.getParent.getFileName.toString + pack.getFileName.toString).toOption

  private def children(folder: Path): Vector[Path] =
    Using(Files.list(folder))(_.iterator().asScala.filter(Files.isDirectory(_)).toVector).getOrElse(Vector.empty)

  private def modified(path: Path): Long = Try(Files.getLastModifiedTime(path).toMillis).getOrElse(Long.MaxValue)

  private def sizeOf(folder: Path): Long =
    Using(Files.walk(folder)) { walk =>
      walk.iterator().asScala.map(file => Try(if (Files.isRegularFile(file)) Files.size(file) else 0L).getOrElse(0L)).sum
    }.getOrElse(0L)

  private def delete(folder: Path): Long = {
    val bytes = sizeOf(folder)
    PackWriter.deleteTree(folder)
    bytes
  }
}

object Janitor {
  val OwnerFile = "owner.pid"
}

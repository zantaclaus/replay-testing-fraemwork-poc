package replay.progress

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.parser.decode
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import replay.model.HourId
import replay.model.UnitProgress
import replay.store.DataLayout
import scala.util.Try

// R16, in the scheduler: reads what the worker of one step of one hour reported last.
@Singleton
class ProgressReader @Inject() (dataLayout: DataLayout) {

  // No file, a file that cannot be read and a file of another process all count as "nothing reported yet".
  // After a resume, the file of the earlier worker may still lie there, so the process id must be the one started.
  def read(session: String, hour: HourId, step: String, pid: Long): Option[UnitProgress] =
    Try(
      Files.readString(
        dataLayout.progressFile(session = session, hour = hour, step = step),
        StandardCharsets.UTF_8
      )
    ).toOption.flatMap(text => decode[UnitProgress](text).toOption).filter(_.pid == pid)
}

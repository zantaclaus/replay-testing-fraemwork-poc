package replay.session

import com.google.inject.Inject
import java.lang.{Long => JavaLong}
import java.nio.ByteBuffer
import com.google.inject.Singleton
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.MessageDigest
import scala.jdk.CollectionConverters._
import scala.util.Using

// R11: a SHA-256 over everything on the replay classpath. If it differs, the code under test changed.
@Singleton
class ClasspathFingerprint @Inject() () {

  def compute(): String = {
    val digest = MessageDigest.getInstance("SHA-256")
    System.getProperty("java.class.path").split(File.pathSeparator).toVector.filter(_.nonEmpty).sorted.foreach {
      entry =>
        filesOf(Paths.get(entry)).foreach { case (name, file) =>
          val content = Files.readAllBytes(file)
          // The length of the name and of the content go in too: two different sets of files can then never
          // give the same stream of bytes.
          val name8 = name.getBytes(StandardCharsets.UTF_8)
          digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(name8.length).array())
          digest.update(name8)
          digest.update(ByteBuffer.allocate(JavaLong.BYTES).putLong(content.length.toLong).array())
          digest.update(content)
        }
    }
    digest.digest().map(byte => f"$byte%02x").mkString
  }

  private def filesOf(entry: Path): Vector[(String, Path)] =
    if (Files.isDirectory(entry))
      Using.resource(Files.walk(entry)) { walk =>
        walk.iterator().asScala.filter(Files.isRegularFile(_)).toVector.map(file =>
          entry.relativize(file).toString -> file
        ).sortBy(_._1)
      }
    else if (Files.isRegularFile(entry)) Vector(entry.getFileName.toString -> entry)
    else Vector.empty
}

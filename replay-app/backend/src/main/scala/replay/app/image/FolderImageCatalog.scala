package replay.app.image

import io.circe.Decoder
import io.circe.generic.semiauto.deriveDecoder
import io.circe.parser.decode
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Instant
import replay.app.model.ImageRef
import scala.jdk.CollectionConverters._
import scala.util.Try
import scala.util.Using

// The stand-in for the image registry. Every folder under the root that holds an image.json is one image:
//
//     <root>/<any name>/image.json    {"repository": "demo/task-service", "tag": "demo-1"}
//     <root>/<any name>/lib/*.jar     the task handlers, their adapters and fakes
//     <root>/<any name>/sources/      optional: the source files of the task handlers
//
// The digest is computed from the jars, so a rebuilt image gets another digest, as it would in a registry.
// An image.json can also say when the image was pushed: "pushedAt": "2026-12-02T08:40:00Z".
// Without it, the image was pushed when its image.json was written.
final class FolderImageCatalog(root: Path) extends ImageCatalog {

  import FolderImageCatalog._

  override def list(): Vector[Image] =
    folders.flatMap(read).map(_._1).sortBy(image => (image.pushedAt, image.ref.reference)).reverse

  override def find(reference: String): Option[Image] = list().find(_.ref.reference == reference)

  override def files(ref: ImageRef): Either[String, ImageFiles] =
    folders.flatMap(read).collectFirst { case (image, folder) if image.ref == ref => folder } match {
      case Some(folder) =>
        val sources = folder.resolve(SourcesFolder)
        Right(ImageFiles(jars = jars(folder), sourceRoot = Some(sources).filter(Files.isDirectory(_))))
      case None =>
        Left(s"The image ${ref.reference} with digest ${ref.digest.take(ShortDigest)} is not in the registry any more.")
    }

  private def folders: Vector[Path] =
    if (Files.isDirectory(root))
      Using.resource(Files.list(root))(_.iterator().asScala.toVector).filter(Files.isDirectory(_))
    else Vector.empty

  // A folder that cannot be read is not an image. It is left out, and the other images still show.
  private def read(folder: Path): Option[(Image, Path)] = {
    val description = folder.resolve(DescriptionFile)
    for {
      text <- Try(Files.readString(description, StandardCharsets.UTF_8)).toOption
      named <- decode[Description](text).toOption
      if NamePattern.matches(named.repository) && NamePattern.matches(named.tag)
      found = jars(folder)
      if found.nonEmpty
    } yield Image(
      ref = ImageRef(repository = named.repository, tag = named.tag, digest = digest(found)),
      pushedAt = named.pushedAt.getOrElse(Files.getLastModifiedTime(description).toInstant)
    ) -> folder
  }

  private def jars(folder: Path): Vector[Path] = {
    val lib = folder.resolve(LibFolder)
    if (Files.isDirectory(lib))
      Using.resource(Files.list(lib))(_.iterator().asScala.toVector)
        .filter(file => Files.isRegularFile(file) && file.getFileName.toString.endsWith(".jar"))
        .sortBy(_.getFileName.toString)
    else Vector.empty
  }
}

object FolderImageCatalog {
  private val DescriptionFile = "image.json"
  private val LibFolder = "lib"
  private val SourcesFolder = "sources"
  private val ShortDigest = 19

  // A name goes into a page, a database row and the argument of a process, so only plain names are taken.
  private val NamePattern = "[A-Za-z0-9][A-Za-z0-9._/-]{0,120}".r

  private final case class Description(
      repository: String,
      tag: String,
      pushedAt: Option[Instant]
  )

  private implicit val descriptionDecoder: Decoder[Description] = deriveDecoder

  // SHA-256 over the name, the length and the content of every jar, in the order of the names.
  private def digest(jars: Vector[Path]): String = {
    val sha = MessageDigest.getInstance("SHA-256")
    jars.foreach { jar =>
      val name = jar.getFileName.toString.getBytes(StandardCharsets.UTF_8)
      val content = Files.readAllBytes(jar)
      sha.update(ByteBuffer.allocate(Integer.BYTES).putInt(name.length).array())
      sha.update(name)
      sha.update(ByteBuffer.allocate(java.lang.Long.BYTES).putLong(content.length.toLong).array())
      sha.update(content)
    }
    "sha256:" + sha.digest().map(byte => f"$byte%02x").mkString
  }
}

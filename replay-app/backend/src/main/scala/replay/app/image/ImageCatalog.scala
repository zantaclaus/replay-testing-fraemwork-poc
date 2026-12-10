package replay.app.image

import java.nio.file.Path
import java.time.Instant
import replay.app.model.ImageRef

// One image that a replay can use.
final case class Image(
    ref: ImageRef,
    pushedAt: Instant
)

// What a replay needs from an image, on the disk of the App: the jars with the task handlers and their adapters,
// and the source files when the image holds them. The report shows the source lines that the replay reached.
final case class ImageFiles(
    jars: Vector[Path],
    sourceRoot: Option[Path]
)

// Where the images come from. The demo reads folders (FolderImageCatalog).
// The real App will ask the registry for the list, and copy the jars out of the picked image.
trait ImageCatalog {

  // The newest image first.
  def list(): Vector[Image]

  // The image that `repository:tag` names now.
  def find(reference: String): Option[Image]

  // The files of exactly this build. A tag that moved to another build since is refused.
  def files(ref: ImageRef): Either[String, ImageFiles]
}

package replay.coverage

import com.google.inject.Inject
import com.google.inject.Singleton
import java.nio.file.Files
import java.nio.file.Path
import replay.config.ReplaySettings
import scala.jdk.CollectionConverters._
import scala.util.Try
import scala.util.Using

// Finds the source text of the code in scope, so that the report can show coverage line by line.
@Singleton
class SourceReader @Inject() (replaySettings: ReplaySettings) {

  private val PackageClause = """\s*package\s+([\w.]+)\s*;?\s*""".r

  // Every file under the source roots, by its name. A class file knows the name of its source file, not its folder.
  private lazy val filesByName: Map[String, Vector[Path]] =
    replaySettings.sourceRoots
      .filter(Files.isDirectory(_))
      .flatMap(root => Using.resource(Files.walk(root))(_.iterator().asScala.filter(Files.isRegularFile(_)).toVector))
      .groupBy(_.getFileName.toString)

  // The lines of the source file of a class in `packageName`. Empty when no source root holds it.
  def read(packageName: String, sourceFile: String): Vector[String] = {
    val candidates = filesByName.getOrElse(sourceFile, Vector.empty).flatMap(linesOf)
    // Scala does not tie a file to the folder of its package, so the package clause decides.
    candidates
      .find(lines => declaredPackage(lines) == packageName)
      .orElse(candidates.headOption.filter(_ => candidates.size == 1))
      .getOrElse(Vector.empty)
  }

  private def linesOf(file: Path): Option[Vector[String]] =
    Try(Files.readAllLines(file).asScala.toVector).toOption

  // `package a.b` followed by `package c` declares a.b.c.
  private def declaredPackage(lines: Vector[String]): String =
    lines.collect { case PackageClause(name) => name }.mkString(".")
}

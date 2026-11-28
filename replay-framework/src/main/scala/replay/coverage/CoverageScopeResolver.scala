package replay.coverage

import com.google.inject.Inject
import com.google.inject.Singleton
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.jar.JarFile
import replay.adapter.CoverageScope
import replay.model.ReplayError
import scala.jdk.CollectionConverters._
import scala.util.Try
import scala.util.Using

final case class ScopedClass(
    name: String,
    bytes: Array[Byte]
)

// Finds the class files of an adapter's coverage scope on the classpath (R6).
@Singleton
class CoverageScopeResolver @Inject() () {

  private val ClassSuffix = ".class"

  // The classes in scope. A scope entry that matches no class is an error: a typo must not pass as "covered".
  def resolve(scope: CoverageScope): Either[ReplayError, Vector[ScopedClass]] =
    Try(classpath.flatMap(entry => classesIn(entry = entry, scope = scope))).toEither.left
      .map[ReplayError](error => ReplayError.Io(s"cannot read the classes of the coverage scope: $error"))
      .flatMap { found =>
        // The first class with a name wins, as it does when the JVM loads it.
        val classes = found.groupBy(_.name).values.map(_.head).toVector.sortBy(_.name)
        val unmatched =
          scope.packages.filterNot(packageName => classes.exists(scoped => inPackage(scoped.name, packageName))) ++
            scope.helperClasses.filterNot(helper => classes.exists(scoped => isHelper(scoped.name, helper)))
        if (scope.packages.isEmpty && scope.helperClasses.isEmpty)
          Left(ReplayError.Setup("the coverage scope of the adapter is empty"))
        else if (unmatched.isEmpty) Right(classes)
        else Left(ReplayError.Setup(s"coverage scope entries that match no class: ${unmatched.mkString(", ")}"))
      }

  // The same scope in the syntax of the JaCoCo agent's `includes` option.
  def agentIncludes(scope: CoverageScope): String =
    (scope.packages.map(_ + ".*") ++ scope.helperClasses.flatMap(helper => Seq(helper, helper + "$*"))).mkString(":")

  private def classpath: Vector[Path] =
    System.getProperty("java.class.path").split(File.pathSeparator).toVector.filter(_.nonEmpty).map(Paths.get(_))

  private def classesIn(entry: Path, scope: CoverageScope): Vector[ScopedClass] =
    if (Files.isDirectory(entry))
      Using.resource(Files.walk(entry)) { walk =>
        walk.iterator().asScala.filter(_.toString.endsWith(ClassSuffix)).toVector.flatMap { file =>
          val name = className(entry.relativize(file).toString.replace(File.separatorChar, '/'))
          if (inScope(name = name, scope = scope)) Some(ScopedClass(name = name, bytes = Files.readAllBytes(file)))
          else None
        }
      }
    else if (Files.isRegularFile(entry) && entry.toString.endsWith(".jar"))
      Using.resource(new JarFile(entry.toFile)) { jar =>
        jar.entries().asScala.filter(_.getName.endsWith(ClassSuffix)).toVector.flatMap { packed =>
          val name = className(packed.getName)
          if (inScope(name = name, scope = scope))
            Some(ScopedClass(name = name, bytes = Using.resource(jar.getInputStream(packed))(_.readAllBytes())))
          else None
        }
      }
    else Vector.empty

  private def className(path: String): String = path.stripSuffix(ClassSuffix).replace('/', '.')

  // Specs share the packages of the code they test. They are on the replay classpath, and they are not in scope.
  private def inScope(name: String, scope: CoverageScope): Boolean =
    if (name.takeWhile(_ != '$').endsWith(CoverageScopeResolver.SpecSuffix)) false
    else
      scope.packages.exists(packageName => inPackage(name, packageName)) ||
      scope.helperClasses.exists(helper => isHelper(name, helper))

  private def inPackage(name: String, packageName: String): Boolean = name.startsWith(packageName + ".")

  private def isHelper(name: String, helper: String): Boolean = name == helper || name.startsWith(helper + "$")
}

object CoverageScopeResolver {
  val SpecSuffix = "Spec"
}

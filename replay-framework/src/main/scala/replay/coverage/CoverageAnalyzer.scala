package replay.coverage

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec
import java.nio.file.Path
import org.jacoco.core.analysis.Analyzer
import org.jacoco.core.analysis.CoverageBuilder
import org.jacoco.core.analysis.IClassCoverage
import org.jacoco.core.analysis.ICounter
import org.jacoco.core.analysis.IMethodCoverage
import org.jacoco.core.tools.ExecFileLoader
import replay.model.ReplayError
import scala.jdk.CollectionConverters._
import scala.util.Try

// One line of the adapter's scope that no replayed run reached, or reached only in part.
final case class CoverageGap(
    className: String,
    sourceFile: String,
    line: Int,
    kind: String
)

object CoverageGap {
  val NeverRun = "never run"
  val PartlyRun = "partly run"

  implicit val codec: Codec[CoverageGap] = deriveCodec
}

// The lines of one source file that hold code of the scope, by what the replayed runs did with them.
final case class FileCoverage(
    packageName: String,
    sourceFile: String,
    covered: Vector[Int],
    partlyRun: Vector[Int],
    neverRun: Vector[Int]
) {
  def lines: Int = covered.size + partlyRun.size + neverRun.size
}

// `lines` and `coveredLines` count source lines, as `files` lists them. `gaps` names the class of every gap.
final case class CoverageMeasurement(
    classes: Int,
    lines: Int,
    coveredLines: Int,
    gaps: Vector[CoverageGap],
    files: Vector[FileCoverage]
)

// R6: merges the coverage data of all replay workers and lists the lines that were never or only partly run.
// Code that the compiler wrote and nobody can call from the new path is left out, so every gap is worth reading.
@Singleton
class CoverageAnalyzer @Inject() (generatedCodeScanner: GeneratedCodeScanner) {

  // Methods the compiler adds to every case class. They sit on the line of the class declaration.
  private val CaseClassMethods = Set(
    "copy",
    "productPrefix",
    "productArity",
    "productElement",
    "productElementName",
    "productElementNames",
    "productIterator",
    "canEqual",
    "hashCode",
    "equals",
    "toString"
  )
  private val CompanionMethods =
    Set("apply", "unapply", "toString", "readResolve", "writeReplace", "tupled", "curried", "<init>", "<clinit>")
  private val DefaultArgument = ".*\\$default\\$\\d+".r
  // new, dup, load, (box,) invokespecial, athrow: the instructions that build and throw one MatchError.
  private val MatchErrorInstructions = 8
  // The "goto" through which the last case of a match reaches that MatchError. It sits on the line of the case.
  private val HopInstructions = 1
  // pop, load, ifnull, goto: the null branch of one `==`, with its three branch outcomes.
  private val NullCheckInstructions = 4
  private val NullCheckBranches = 3
  private val Covered = "covered"

  def analyze(executionFiles: Vector[Path], classes: Vector[ScopedClass]): Either[ReplayError, CoverageMeasurement] =
    Try {
      val loader = new ExecFileLoader
      executionFiles.foreach(file => loader.load(file.toFile))
      val builder = new CoverageBuilder
      val analyzer = new Analyzer(loader.getExecutionDataStore, builder)
      classes.foreach(scoped => analyzer.analyzeClass(scoped.bytes, scoped.name))

      val analyzed = builder.getClasses.asScala.toVector.sortBy(_.getName)
      val generated =
        classes.map(scoped => scoped.name.replace('.', '/') -> generatedCodeScanner.scan(scoped.bytes)).toMap
      // A case class and its companion are two classes of one source file. Both put generated methods on its line.
      val declarationLines = analyzed.groupBy(sourceOf).map { case (source, sameFile) =>
        source -> sameFile.flatMap(_.getMethods.asScala.filter(_.getName == "productArity").map(_.getFirstLine)).toSet
      }
      val lines = analyzed.map { coverage =>
        sourceOf(coverage) -> classLines(
          coverage = coverage,
          generated = generated.get(coverage.getName),
          declarationLines = declarationLines.getOrElse(sourceOf(coverage), Set.empty)
        )
      }
      val files = lines.groupMap(_._1)(_._2).toVector.sortBy(_._1).collect {
        case ((packageName, sourceFile), ofClasses) if sourceFile.nonEmpty =>
          fileCoverage(packageName = packageName.replace('/', '.'), sourceFile = sourceFile, lines = ofClasses.flatten)
      }
      CoverageMeasurement(
        classes = analyzed.size,
        lines = files.map(_.lines).sum,
        coveredLines = files.map(_.covered.size).sum,
        gaps = lines.flatMap(_._2).collect { case (gap, Some(kind)) => gap.copy(kind = kind) },
        files = files
      )
    }.toEither.left.map(error => ReplayError.Io(s"cannot analyse the coverage data: $error"))

  // One source line can hold code of several classes, for example a class and its companion. The line is covered
  // only when all of that code ran, and never run only when none of it did.
  private def fileCoverage(
      packageName: String,
      sourceFile: String,
      lines: Vector[(CoverageGap, Option[String])]
  ): FileCoverage = {
    val kindOfLine = lines.groupMap(_._1.line)(_._2).map { case (number, kinds) =>
      val kind =
        if (kinds.forall(_.isEmpty)) Covered
        else if (kinds.forall(_.contains(CoverageGap.NeverRun))) CoverageGap.NeverRun
        else CoverageGap.PartlyRun
      number -> kind
    }
    def numbers(kind: String): Vector[Int] = kindOfLine.collect { case (number, `kind`) => number }.toVector.sorted
    FileCoverage(
      packageName = packageName,
      sourceFile = sourceFile,
      covered = numbers(Covered),
      partlyRun = numbers(CoverageGap.PartlyRun),
      neverRun = numbers(CoverageGap.NeverRun)
    )
  }

  private def sourceOf(coverage: IClassCoverage): (String, String) =
    (coverage.getPackageName, Option(coverage.getSourceFileName).getOrElse(""))

  // Every line of the class that holds code, with the kind of gap when it has one.
  private def classLines(
      coverage: IClassCoverage,
      generated: Option[GeneratedCode],
      declarationLines: Set[Int]
  ): Vector[(CoverageGap, Option[String])] = {
    val isCompanion = coverage.getName.endsWith("$")
    val written = coverage.getMethods.asScala.toVector.filterNot { method =>
      isGenerated(
        method = method,
        isCompanion = isCompanion,
        generated = generated,
        declarationLines = declarationLines
      )
    }
    val numbers =
      written.filter(_.getFirstLine > 0).flatMap(method => method.getFirstLine to method.getLastLine).distinct.sorted
    numbers.flatMap { number =>
      val parts = written.map(_.getLine(number))
      val status = parts.foldLeft(ICounter.EMPTY)((combined, part) => combined | part.getStatus)
      val missedInstructions = parts.map(_.getInstructionCounter.getMissedCount).sum
      val missedBranches = parts.map(_.getBranchCounter.getMissedCount).sum
      // Partly run only because of branches the compiler added and the new path can never take.
      val onlyCompilerBranches = generated.exists { code =>
        val sites = code.matchErrorSites.getOrElse(number, 0)
        val jumps = code.matchErrorJumps.getOrElse(number, 0)
        val nullChecks = code.nullSafeEquals.getOrElse(number, 0)
        sites + jumps + nullChecks > 0 &&
        missedInstructions <= sites * MatchErrorInstructions + jumps * HopInstructions + nullChecks * NullCheckInstructions &&
        missedBranches <= jumps + nullChecks * NullCheckBranches
      }
      val gap = CoverageGap(
        className = coverage.getName.replace('/', '.'),
        sourceFile = Option(coverage.getSourceFileName).getOrElse(""),
        line = number,
        kind = ""
      )
      status match {
        case ICounter.EMPTY => None
        case ICounter.NOT_COVERED => Some(gap -> Some(CoverageGap.NeverRun))
        case ICounter.PARTLY_COVERED if onlyCompilerBranches => Some(gap -> None)
        case ICounter.PARTLY_COVERED => Some(gap -> Some(CoverageGap.PartlyRun))
        case _ => Some(gap -> None)
      }
    }
  }

  private def isGenerated(
      method: IMethodCoverage,
      isCompanion: Boolean,
      generated: Option[GeneratedCode],
      declarationLines: Set[Int]
  ): Boolean = {
    val name = method.getName
    val onDeclaration = method.getFirstLine == method.getLastLine && declarationLines.contains(method.getFirstLine)
    DefaultArgument.matches(name) ||
    generated.exists(_.forwarders.contains(name + method.getDesc)) ||
    (onDeclaration && (CaseClassMethods.contains(name) || (isCompanion && CompanionMethods.contains(name))))
  }
}

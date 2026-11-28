package replay.coverage

import java.nio.file.Files
import java.nio.file.Path
import org.jacoco.core.data.ExecutionDataStore
import org.jacoco.core.data.ExecutionDataWriter
import org.jacoco.core.data.SessionInfoStore
import org.jacoco.core.instr.Instrumenter
import org.jacoco.core.runtime.LoggerRuntime
import org.jacoco.core.runtime.RuntimeData
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.adapter.CoverageScope
import scala.util.Using

class CoverageAnalyzerSpec extends AnyWordSpec with Matchers {

  private val fixture = "replay.coverage.fixture"
  private val driver = Vector(s"$fixture.ShapeDriver", s"$fixture.ShapeDriver$$")
  private val measured =
    Vector("Shape", "Circle", "Circle$", "Square", "Square$", "ShapeMath", "ShapeMath$").map(name => s"$fixture.$name")
  private val scope = CoverageScope(
    packages = Seq.empty,
    helperClasses = Seq(s"$fixture.ShapeMath", s"$fixture.Circle", s"$fixture.Square")
  )

  private def bytesOf(name: String): Array[Byte] =
    Using.resource(getClass.getResourceAsStream(s"/${name.replace('.', '/')}.class"))(_.readAllBytes())

  // Loads instrumented copies of the fixture classes, so that running them really records coverage.
  private final class InstrumentedLoader(definitions: Map[String, Array[Byte]])
      extends ClassLoader(getClass.getClassLoader) {
    override def loadClass(name: String, resolve: Boolean): Class[_] =
      definitions.get(name) match {
        case Some(bytes) => Option(findLoadedClass(name)).getOrElse(defineClass(name, bytes, 0, bytes.length))
        case None => super.loadClass(name, resolve)
      }
  }

  // Runs ShapeDriver.run() under the JaCoCo runtime and writes what it recorded, as a replay worker would.
  private def record(): Path = {
    val runtime = new LoggerRuntime
    val instrumenter = new Instrumenter(runtime)
    val data = new RuntimeData
    runtime.startup(data)
    val loader = new InstrumentedLoader((driver ++ measured).map(name =>
      name -> instrumenter.instrument(bytesOf(name), name)
    ).toMap)
    loader.loadClass(driver.head).getMethod("run").invoke(null)
    val executed = new ExecutionDataStore
    val sessions = new SessionInfoStore
    data.collect(executed, sessions, false)
    runtime.shutdown()
    val file = Files.createTempFile("replay-coverage-spec", ".exec")
    Using.resource(Files.newOutputStream(file)) { out =>
      val writer = new ExecutionDataWriter(out)
      sessions.accept(writer)
      executed.accept(writer)
    }
    file
  }

  private val classes = new CoverageScopeResolver().resolve(scope).fold(error => fail(error.message), identity)
  private val analyzer = new CoverageAnalyzer(new GeneratedCodeScanner)

  "CoverageAnalyzer" should {
    "list the lines that were never or only partly run, and nothing the compiler generated" in {
      val measurement = analyzer.analyze(executionFiles = Vector(record()), classes = classes)

      // In ShapeMath: the `if (loud)` line was run one way only, its `else` line and `unused` were never run.
      // Not listed: case-class methods, the match default, the null check of `==`, the default argument, the forwarder.
      measurement.map(_.gaps.map(gap => (gap.className, gap.sourceFile, gap.kind))) shouldBe Right(
        Vector(
          (s"$fixture.ShapeMath", "Shapes.scala", "partly run"),
          (s"$fixture.ShapeMath", "Shapes.scala", "never run"),
          (s"$fixture.ShapeMath", "Shapes.scala", "never run")
        )
      )
      measurement.map(found => (found.classes, found.lines - found.coveredLines)) shouldBe Right((6, 3))
    }

    "say for every source line with code whether it was run, partly run or never run" in {
      val measurement = analyzer.analyze(executionFiles = Vector(record()), classes = classes)

      // Line numbers of fixture/Shapes.scala. Line 20 holds only the default argument, which the compiler wrote.
      measurement.map(_.files) shouldBe Right(
        Vector(
          FileCoverage(
            packageName = fixture,
            sourceFile = "Shapes.scala",
            covered = Vector(7, 9, 11, 13, 14, 15, 18, 27, 28),
            partlyRun = Vector(21),
            neverRun = Vector(22, 24)
          )
        )
      )
      measurement.map(found => (found.lines, found.coveredLines)) shouldBe Right((12, 9))
    }

    "report every line of code as never run when no worker left coverage data" in {
      val measurement = analyzer.analyze(executionFiles = Vector.empty, classes = classes)

      measurement.map(found => (found.coveredLines, found.gaps.map(_.kind).distinct)) shouldBe Right((
        0,
        Vector("never run")
      ))
    }
  }
}

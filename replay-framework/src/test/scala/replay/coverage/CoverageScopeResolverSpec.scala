package replay.coverage

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.adapter.CoverageScope
import replay.model.ReplayError

class CoverageScopeResolverSpec extends AnyWordSpec with Matchers {

  private val resolver = new CoverageScopeResolver
  private val fixture = "replay.coverage.fixture"

  "CoverageScopeResolver" should {
    "find the classes of a package, with their companions" in {
      resolver.resolve(CoverageScope(packages = Seq(fixture), helperClasses = Seq.empty)).map(
        _.map(_.name)
      ) shouldBe Right(
        Vector(
          s"$fixture.Circle",
          s"$fixture.Circle$$",
          s"$fixture.Shape",
          s"$fixture.ShapeDriver",
          s"$fixture.ShapeDriver$$",
          s"$fixture.ShapeMath",
          s"$fixture.ShapeMath$$",
          s"$fixture.Square",
          s"$fixture.Square$$"
        )
      )
    }

    "find a named helper class and leave specs of the same package out" in {
      val scope = CoverageScope(packages = Seq("replay.coverage"), helperClasses = Seq(s"$fixture.ShapeMath"))
      val found = resolver.resolve(scope).map(_.map(_.name))

      found.map(_.filter(_.endsWith("Spec"))) shouldBe Right(Vector.empty)
      found.map(_.filter(_.contains("ShapeMath"))) shouldBe Right(Vector(
        s"$fixture.ShapeMath",
        s"$fixture.ShapeMath$$"
      ))
      found.map(_.contains("replay.coverage.CoverageAnalyzer")) shouldBe Right(true)
    }

    "refuse a scope entry that matches no class" in {
      val scope = CoverageScope(packages = Seq(fixture, "replay.nowhere"), helperClasses = Seq("replay.Missing"))
      resolver.resolve(scope) shouldBe Left(
        ReplayError.Setup("coverage scope entries that match no class: replay.nowhere, replay.Missing")
      )
    }

    "refuse an empty scope" in {
      resolver.resolve(CoverageScope(packages = Seq.empty, helperClasses = Seq.empty)) shouldBe Left(
        ReplayError.Setup("the coverage scope of the adapter is empty")
      )
    }

    "write the scope in the syntax of the coverage agent" in {
      resolver.agentIncludes(CoverageScope(packages = Seq("a.b", "c"), helperClasses = Seq("d.Helper"))) shouldBe
        "a.b.*:c.*:d.Helper:d.Helper$*"
    }
  }
}

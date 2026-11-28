package replay.coverage

import java.nio.file.Paths
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.CoverageScope
import replay.adapter.ReplayAdapter
import replay.model.ReplayError

class CoverageAgentSpec extends AnyWordSpec with Matchers {

  private def agent(scope: CoverageScope, options: Map[String, String]): CoverageAgent = {
    val adapter = mock(classOf[ReplayAdapter])
    doReturn(scope).when(adapter).coverageScope
    new CoverageAgent(TestSettings.load(options), adapter, new CoverageScopeResolver)
  }

  private val scope = CoverageScope(packages = Seq("replay.coverage.fixture"), helperClasses = Seq.empty)

  "CoverageAgent" should {
    "start a worker with the agent, limited to the scope of the adapter" in {
      val arguments = agent(scope = scope, options = Map.empty).jvmArguments(Paths.get("/data/unit/coverage.exec"))

      arguments.size shouldBe 1
      arguments.head should startWith("-javaagent:")
      arguments.head should include(
        "-runtime.jar=destfile=/data/unit/coverage.exec,includes=replay.coverage.fixture.*,dumponexit=true"
      )
    }

    "add nothing when coverage is switched off" in {
      val off = agent(scope = scope, options = Map("coverage" -> "false"))

      off.jvmArguments(Paths.get("/data/unit/coverage.exec")) shouldBe Vector.empty
      off.check() shouldBe Right(())
    }

    "refuse a scope entry that matches no class before the session starts" in {
      agent(scope = CoverageScope(packages = Seq("replay.nowhere"), helperClasses = Seq.empty), options = Map.empty)
        .check() shouldBe Left(ReplayError.Setup("coverage scope entries that match no class: replay.nowhere"))
    }
  }
}

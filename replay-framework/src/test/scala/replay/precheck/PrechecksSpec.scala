package replay.precheck

import java.nio.file.Path
import java.nio.file.Paths
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.compare.DifferenceRenderer
import replay.compare.RuleEngine
import replay.coverage.CoverageAgent
import replay.model.ReplayError
import replay.replayer.ProductionWiring
import replay.repository.WarehouseConnector
import replay.source.RunSource
import replay.store.DataLayout
import replay.store.Janitor
import replay.store.PackReader
import scala.concurrent.ExecutionContext

class PrechecksSpec extends AnyWordSpec with Matchers {

  private val dataRoot = Paths.get("/data/replay-data")
  private val reportRoot = Paths.get("/work/agent/build/reports/replay")
  private val workTree = Paths.get("/work")

  // The pre-checks of a laptop where the data root lies in `dataTree` and the report folder in `reportTree`.
  private def prechecks(
      dataTree: Option[Path],
      reportTree: Option[Path],
      ignored: Either[String, Boolean]
  ): Prechecks = {
    val gitWorkTrees = mock(classOf[GitWorkTrees])
    doReturn(dataTree).when(gitWorkTrees).enclosing(dataRoot)
    doReturn(reportTree).when(gitWorkTrees).enclosing(reportRoot)
    doReturn(ignored).when(gitWorkTrees).ignores(workTree = workTree, folder = reportRoot)
    new Prechecks(
      replaySettings = TestSettings.load(Map("dataRoot" -> dataRoot.toString, "reportRoot" -> reportRoot.toString)),
      dataLayout = mock(classOf[DataLayout]),
      ruleEngine = mock(classOf[RuleEngine]),
      differenceRenderer = mock(classOf[DifferenceRenderer]),
      productionWiring = mock(classOf[ProductionWiring]),
      runSource = mock(classOf[RunSource]),
      packReader = mock(classOf[PackReader]),
      warehouseConnector = mock(classOf[WarehouseConnector]),
      coverageAgent = mock(classOf[CoverageAgent]),
      janitor = mock(classOf[Janitor]),
      gitWorkTrees = gitWorkTrees
    )(ExecutionContext.global)
  }

  "Prechecks" should {
    "accept a data root outside any repository and a report folder that git ignores" in {
      prechecks(dataTree = None, reportTree = Some(workTree), ignored = Right(true)).storeEnvironment() shouldBe
        Right(())
    }

    "accept a report folder outside any repository without asking git" in {
      prechecks(dataTree = None, reportTree = None, ignored = Left("not asked")).storeEnvironment() shouldBe Right(())
    }

    "refuse a data root inside a git work tree" in {
      prechecks(dataTree = Some(workTree), reportTree = None, ignored = Right(true)).storeEnvironment() shouldBe Left(
        ReplayError.Setup(
          "the data root /data/replay-data is inside the git work tree /work. Choose a folder outside any repository"
        )
      )
    }

    "refuse a report folder that git would commit" in {
      prechecks(dataTree = None, reportTree = Some(workTree), ignored = Right(false)).storeEnvironment() shouldBe Left(
        ReplayError.Setup(
          "the report folder /work/agent/build/reports/replay is inside the git work tree /work and git does not " +
            "ignore it. Add it to .gitignore, or choose another folder with -Preplay.reportRoot=..."
        )
      )
    }

    "refuse a report folder in a work tree when git cannot say whether it is ignored" in {
      prechecks(
        dataTree = None,
        reportTree = Some(workTree),
        ignored = Left("git cannot be started (no such file)")
      ).storeEnvironment() shouldBe Left(
        ReplayError.Setup(
          "cannot check that git ignores the report folder /work/agent/build/reports/replay: " +
            "git cannot be started (no such file)"
        )
      )
    }
  }
}

package replay.precheck

import cats.data.EitherT
import java.nio.file.Path
import java.nio.file.Paths
import java.util.logging.Level
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.stubbing.Answer
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestLog
import replay.TestSettings
import replay.compare.DifferenceRenderer
import replay.compare.RuleEngine
import replay.config.ReplaySettings
import replay.coverage.CoverageAgent
import replay.model.HourId
import replay.model.ReplayError
import replay.progress.ProgressLines
import replay.replayer.ProductionWiring
import replay.repository.WarehouseConnector
import replay.source.RunSource
import replay.store.DataLayout
import replay.store.Janitor
import replay.store.PackReader
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.concurrent.duration.DurationInt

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
    build(
      replaySettings = TestSettings.load(Map("dataRoot" -> dataRoot.toString, "reportRoot" -> reportRoot.toString)),
      runSource = mock(classOf[RunSource]),
      gitWorkTrees = gitWorkTrees
    )
  }

  private def build(replaySettings: ReplaySettings, runSource: RunSource, gitWorkTrees: GitWorkTrees): Prechecks =
    new Prechecks(
      replaySettings = replaySettings,
      dataLayout = mock(classOf[DataLayout]),
      ruleEngine = mock(classOf[RuleEngine]),
      differenceRenderer = mock(classOf[DifferenceRenderer]),
      productionWiring = mock(classOf[ProductionWiring]),
      runSource = runSource,
      packReader = mock(classOf[PackReader]),
      warehouseConnector = mock(classOf[WarehouseConnector]),
      coverageAgent = mock(classOf[CoverageAgent]),
      janitor = mock(classOf[Janitor]),
      gitWorkTrees = gitWorkTrees,
      progressLines = new ProgressLines(replaySettings)
    )(ExecutionContext.global)

  private val first = HourId.parse("2026112810").toOption.get
  private val second = first.next
  private val third = second.next

  private def runs(count: Long): EitherT[Future, ReplayError, Long] =
    EitherT(Future.successful[Either[ReplayError, Long]](Right(count)))

  // A warehouse that counts one hour at a time, and takes `slowMs` to count the second hour.
  private def counting(progressSeconds: Int, slowMs: Long): Prechecks = {
    val runSource = mock(classOf[RunSource])
    doReturn(runs(10L)).when(runSource).countRuns(first)
    doAnswer((_ => {
      Thread.sleep(slowMs)
      runs(20L)
    }): Answer[EitherT[Future, ReplayError, Long]]).when(runSource).countRuns(second)
    doReturn(runs(30L)).when(runSource).countRuns(third)
    build(
      replaySettings = TestSettings.load(
        Map(
          "dataRoot" -> dataRoot.toString,
          "reportRoot" -> reportRoot.toString,
          "warehouseQueries" -> "1",
          "progressSeconds" -> progressSeconds.toString
        )
      ),
      runSource = runSource,
      gitWorkTrees = mock(classOf[GitWorkTrees])
    )
  }

  private def counted(prechecks: Prechecks): (Either[ReplayError, Map[HourId, Long]], Vector[(Level, String)]) =
    TestLog.of(classOf[Prechecks]) {
      Await.result(
        prechecks.window(toSync = Vector(first, second, third), keep = Set.empty).value,
        30.seconds
      ).map(_.runsToSync)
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

    "report how far the count is when a progress interval has passed, and not after the last hour" in {
      counted(counting(progressSeconds = 1, slowMs = 1100L)) shouldBe (
        Right(Map(first -> 10L, second -> 20L, third -> 30L)) ->
          Vector(Level.INFO -> "pre-checks  counting runs · 2 of 3 hours · 30 runs so far")
      )
    }

    "count without a line when the count is quick, or when the progress lines are turned off" in {
      val counts = Right(Map(first -> 10L, second -> 20L, third -> 30L))

      counted(counting(progressSeconds = 1, slowMs = 0L)) shouldBe (counts -> Vector.empty)
      counted(counting(progressSeconds = 0, slowMs = 1100L)) shouldBe (counts -> Vector.empty)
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

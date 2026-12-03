package replay.cli

import com.google.inject.Guice
import java.nio.file.Files
import java.time.Clock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AsyncWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.config.ReplayOptions
import replay.config.ReplaySettings
import replay.fixture.FixtureAdapter
import replay.mock.SyntheticRunSource
import replay.repository.EnvWarehouseConnector
import replay.repository.JdbcWarehouseRepository
import replay.repository.WarehouseConnector
import replay.repository.WarehouseRepository
import replay.source.RunSource
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

class ReplayModuleSpec extends AsyncWordSpec with Matchers {

  private val options = ReplayOptions(
    Map(
      "agent" -> FixtureAdapter.Name,
      "dataRoot" -> Files.createTempDirectory("replay-module-spec").toString,
      "reportRoot" -> Files.createTempDirectory("replay-module-spec-reports").toString
    )
  )
  private val settings = TestSettings.load(options.values)
  private val adapter = new FixtureAdapter
  private val injector =
    Guice.createInjector(new ReplayModule(settings = settings, adapter = adapter, options = options))

  "ReplayModule" should {
    "hand out the settings, the adapter and the options it was built with" in {
      injector.getInstance(classOf[ReplaySettings]) should be theSameInstanceAs settings
      injector.getInstance(classOf[ReplayAdapter]) should be theSameInstanceAs adapter
      injector.getInstance(classOf[ReplayOptions]) should be theSameInstanceAs options
    }

    "give the time of now in the production zone" in {
      val clock = injector.getInstance(classOf[Clock])

      clock.getZone shouldBe settings.productionZone
      math.abs(clock.millis() - System.currentTimeMillis()) should be < 60000L
    }

    "read recorded runs from the stand-in warehouse unless the settings name another source" in {
      injector.getInstance(classOf[RunSource]) shouldBe a[SyntheticRunSource]
    }

    "know the warehouse repository and the connector that reads its login from the environment" in {
      injector.getInstance(classOf[WarehouseRepository]) shouldBe a[JdbcWarehouseRepository]
      injector.getInstance(classOf[WarehouseConnector]) shouldBe an[EnvWarehouseConnector]
    }

    "run the framework's work on daemon threads named replay, in one pool for every class" in {
      val pool = injector.getInstance(classOf[ExecutionContext])

      injector.getInstance(classOf[ExecutionContext]) should be theSameInstanceAs pool
      Future((Thread.currentThread().getName, Thread.currentThread().isDaemon))(pool).map(_ shouldBe (("replay", true)))
    }

    "be all that Guice needs to build every command" in {
      val commands = Vector[Class[_ <: Command]](
        classOf[ReplayCommand],
        classOf[ReplayRunCommand],
        classOf[ReplayCompareCommand],
        classOf[ReplaySyncCommand],
        classOf[ReplayReportCommand],
        classOf[ReplayProbeCommand],
        classOf[ReplayCleanCommand],
        classOf[ReplayWatchCommand],
        classOf[UnitWorkerCommand]
      )

      commands.map(command => injector.getInstance(command).getClass) shouldBe commands
    }
  }
}

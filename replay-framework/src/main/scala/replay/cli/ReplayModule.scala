package replay.cli

import com.google.inject.AbstractModule
import java.time.Clock
import java.util.concurrent.Executors
import replay.adapter.ReplayAdapter
import replay.config.ReplayOptions
import replay.config.ReplaySettings
import replay.mock.SyntheticRunSource
import replay.repository.EnvWarehouseConnector
import replay.repository.JdbcWarehouseRepository
import replay.repository.WarehouseConnector
import replay.repository.WarehouseRepository
import replay.source.RunSource
import replay.source.WarehouseRunSource
import scala.concurrent.ExecutionContext

// The framework's own wiring. The agent's production wiring is a separate injector (see ProductionWiring).
final class ReplayModule(settings: ReplaySettings, adapter: ReplayAdapter, options: ReplayOptions)
    extends AbstractModule {

  override def configure(): Unit = {
    bind(classOf[ReplaySettings]).toInstance(settings)
    bind(classOf[ReplayAdapter]).toInstance(adapter)
    bind(classOf[ReplayOptions]).toInstance(options)
    bind(classOf[Clock]).toInstance(Clock.system(settings.productionZone))
    bind(classOf[WarehouseRepository]).to(classOf[JdbcWarehouseRepository])
    bind(classOf[WarehouseConnector]).to(classOf[EnvWarehouseConnector])
    settings.sourceKind match {
      case ReplayModule.Jdbc => bind(classOf[RunSource]).to(classOf[WarehouseRunSource])
      case _ => bind(classOf[RunSource]).to(classOf[SyntheticRunSource])
    }
    bind(classOf[ExecutionContext]).toInstance(
      ExecutionContext.fromExecutorService(Executors.newCachedThreadPool { (task: Runnable) =>
        val thread = new Thread(task, "replay")
        thread.setDaemon(true)
        thread
      })
    )
  }
}

object ReplayModule {
  val Synthetic = "synthetic"
  val Jdbc = "jdbc"
}

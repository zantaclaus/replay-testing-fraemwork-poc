package sample.agent.wiring

import com.google.inject.AbstractModule
import java.time.Clock
import sample.agent.client.CatalogClient
import sample.agent.client.HttpCatalogClient
import sample.agent.client.HttpNotifierClient
import sample.agent.client.HttpQuotaClient
import sample.agent.client.NotifierClient
import sample.agent.client.QuotaClient
import scala.concurrent.ExecutionContext

// The production dependency wiring of the sample agent. Replay uses it as it is and replaces only the three clients.
final class SampleAgentModule extends AbstractModule {

  override def configure(): Unit = {
    bind(classOf[CatalogClient]).to(classOf[HttpCatalogClient])
    bind(classOf[QuotaClient]).to(classOf[HttpQuotaClient])
    bind(classOf[NotifierClient]).to(classOf[HttpNotifierClient])
    bind(classOf[Clock]).toInstance(Clock.systemUTC())
    bind(classOf[ExecutionContext]).toInstance(ExecutionContext.global)
  }
}

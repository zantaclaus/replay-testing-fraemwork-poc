package replay.repository

import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.config.Environment
import replay.model.ReplayError

class EnvWarehouseConnectorSpec extends AnyWordSpec with Matchers {

  private def connector(url: String, user: Option[String], password: Option[String]): EnvWarehouseConnector = {
    val environment = mock(classOf[Environment])
    doReturn(user).when(environment).get("REPLAY_WAREHOUSE_USER")
    doReturn(password).when(environment).get("REPLAY_WAREHOUSE_PASSWORD")
    new EnvWarehouseConnector(TestSettings.load(Map("warehouse.url" -> url)), environment)
  }

  private val url = "jdbc:mysql://warehouse.example:9030/analytics"

  "EnvWarehouseConnector" should {
    "accept a URL without a login when both environment variables are set" in {
      connector(url = url, user = Some("reader"), password = Some("made-up")).check() shouldBe Right(())
    }

    "refuse to work without the two environment variables" in {
      val expected = Left(
        ReplayError.Setup("the warehouse login is missing: set REPLAY_WAREHOUSE_USER and REPLAY_WAREHOUSE_PASSWORD")
      )
      connector(url = url, user = Some("reader"), password = None).check() shouldBe expected
      connector(url = url, user = None, password = Some("made-up")).borrow() shouldBe expected
    }

    "refuse a URL that holds a login" in {
      val expected = Left(
        ReplayError.Setup("replay.warehouse.url must not hold a login. The login comes from the environment only")
      )
      connector(url = s"$url?user=reader&password=made-up", user = Some("reader"), password = Some("made-up"))
        .check() shouldBe expected
      connector(
        url = "jdbc:mysql://reader:made-up@warehouse.example:9030/analytics",
        user = Some("reader"),
        password = Some("made-up")
      ).check() shouldBe expected
    }

    "refuse to work without a URL" in {
      connector(url = "", user = Some("reader"), password = Some("made-up")).check() shouldBe Left(
        ReplayError.Setup("replay.warehouse.url is not set")
      )
    }
  }
}

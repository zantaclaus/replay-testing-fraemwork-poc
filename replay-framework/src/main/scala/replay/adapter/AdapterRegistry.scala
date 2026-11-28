package replay.adapter

import java.util.ServiceLoader
import replay.model.ReplayError
import scala.jdk.CollectionConverters._

object AdapterRegistry {

  def find(name: String): Either[ReplayError, ReplayAdapter] = {
    val adapters = ServiceLoader.load(classOf[ReplayAdapter]).asScala.toVector
    adapters
      .find(_.name == name)
      .toRight(
        ReplayError.Setup(
          s"no adapter named '$name'. Registered adapters: ${adapters.map(_.name).sorted.mkString(", ")}"
        )
      )
  }
}

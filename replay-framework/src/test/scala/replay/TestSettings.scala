package replay

import com.typesafe.config.ConfigFactory
import replay.config.ReplayOptions
import replay.config.ReplaySettings

object TestSettings {

  def load(options: Map[String, String] = Map.empty): ReplaySettings =
    ReplaySettings
      .load(options = ReplayOptions(options), adapterSettings = ConfigFactory.empty())
      .fold(error => throw new IllegalStateException(error.message), identity)
}

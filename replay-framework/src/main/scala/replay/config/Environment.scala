package replay.config

import com.google.inject.Inject
import com.google.inject.Singleton

// The process environment, behind a class so that a spec can stand in for it.
@Singleton
class Environment @Inject() () {

  def get(name: String): Option[String] = sys.env.get(name).filter(_.nonEmpty)
}

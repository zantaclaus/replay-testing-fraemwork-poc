package replay.app.lister

import java.util.ServiceLoader
import replay.adapter.ReplayAdapter
import scala.jdk.CollectionConverters._

// Prints the name of every adapter on the classpath, one line each. The Replay App starts it in a JVM of its own
// on the jars of one image, so code of an image never runs inside the App.
object ListAdaptersMain {
  val LinePrefix = "adapter "

  def main(arguments: Array[String]): Unit =
    ServiceLoader.load(classOf[ReplayAdapter]).asScala.map(_.name).toVector.sorted.foreach { name =>
      println(LinePrefix + name)
    }
}

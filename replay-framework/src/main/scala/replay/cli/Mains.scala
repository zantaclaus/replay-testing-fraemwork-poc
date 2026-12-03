package replay.cli

// The entry points the Gradle tasks call. Each one only names its command.

object ReplayMain {
  def main(arguments: Array[String]): Unit = Bootstrap.exit(arguments = arguments, command = classOf[ReplayCommand])
}

object ReplayRunMain {
  def main(arguments: Array[String]): Unit = Bootstrap.exit(arguments = arguments, command = classOf[ReplayRunCommand])
}

object ReplayCompareMain {
  def main(arguments: Array[String]): Unit =
    Bootstrap.exit(arguments = arguments, command = classOf[ReplayCompareCommand])
}

object ReplaySyncMain {
  def main(arguments: Array[String]): Unit = Bootstrap.exit(arguments = arguments, command = classOf[ReplaySyncCommand])
}

object ReplayReportMain {
  def main(arguments: Array[String]): Unit =
    Bootstrap.exit(arguments = arguments, command = classOf[ReplayReportCommand])
}

object ReplayProbeMain {
  def main(arguments: Array[String]): Unit =
    Bootstrap.exit(arguments = arguments, command = classOf[ReplayProbeCommand])
}

object ReplayCleanMain {
  def main(arguments: Array[String]): Unit =
    Bootstrap.exit(arguments = arguments, command = classOf[ReplayCleanCommand])
}

object ReplayWatchMain {
  def main(arguments: Array[String]): Unit =
    Bootstrap.exit(arguments = arguments, command = classOf[ReplayWatchCommand])
}

object UnitWorkerMain {
  def main(arguments: Array[String]): Unit = Bootstrap.exit(arguments = arguments, command = classOf[UnitWorkerCommand])
}

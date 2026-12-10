package replay.app.run

import java.nio.file.Path
import replay.app.TestData
import scala.collection.mutable
import scala.concurrent.duration.FiniteDuration

// Stands in for the child JVMs of a spec: it starts nothing, and it remembers every command it was given.
// `onRun` plays the command: it may write what the framework would write, and it gives the exit code.
final class FakeChildJvm(
    onRun: ChildCommand => Int = _ => 0,
    logText: ChildCommand => String = _ => "",
    printed: Either[String, Vector[String]] = Right(Vector("adapter fixture"))
) extends ChildJvm {

  private val seen = mutable.ListBuffer.empty[ChildCommand]

  def commands: Vector[ChildCommand] = synchronized(seen.toVector)

  def ran: Vector[ChildCommand] = commands.filterNot(_.mainClass == FakeChildJvm.ListerMain)

  def listed: Vector[ChildCommand] = commands.filter(_.mainClass == FakeChildJvm.ListerMain)

  override def run(command: ChildCommand, log: Path): Either[String, Int] = {
    synchronized(seen += command)
    TestData.write(log, logText(command))
    Right(onRun(command))
  }

  override def capture(command: ChildCommand, limit: FiniteDuration): Either[String, Vector[String]] = {
    synchronized(seen += command)
    printed
  }

  override def stopAll(): Unit = ()
}

object FakeChildJvm {
  val PullMain = "replay.cli.ReplaySyncMain"
  val ReplayMain = "replay.cli.ReplayMain"
  val ListerMain = "replay.app.lister.ListAdaptersMain"

  // The value of one --name=value argument of a command.
  def argument(command: ChildCommand, name: String): Option[String] =
    command.arguments.collectFirst { case text if text.startsWith(s"--$name=") => text.stripPrefix(s"--$name=") }

  // What the framework leaves when a replay ends well: one folder for its session, with a report in it.
  def writeReport(command: ChildCommand, runs: Long, mismatch: Long): Unit =
    argument(command = command, name = "reportRoot").foreach { reportRoot =>
      val folder = Path.of(reportRoot).resolve("20261210-164814-2a25")
      TestData.write(
        folder.resolve("report.json"),
        s"""{"schemaVersion": 3, "session": "20261210-164814-2a25", "agent": "fixture",
           |"totals": {"runs": $runs, "verdicts": {"match": ${runs - mismatch}, "mismatch": $mismatch}, "errorShare": 0.0},
           |"groups": [{"verdict": "mismatch", "reasonKind": "difference", "reason": "state /total changed",
           |  "runs": $mismatch, "share": 0.05, "firstHour": "2026120100", "lastHour": "2026120102",
           |  "examples": [], "differences": [], "reproduce": "x"}],
           |"coverage": {"verdict": "no verdict", "why": [], "measured": false, "classes": 0, "lines": 0,
           |  "coveredLines": 0, "gapCount": 0, "gaps": [], "files": []}}""".stripMargin
      )
      TestData.write(folder.resolve("report.html"), "<!doctype html><html><body>the full report</body></html>")
      ()
    }
}

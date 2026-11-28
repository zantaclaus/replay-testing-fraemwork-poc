package replay.cli

import io.circe.jawn.decode
import io.circe.syntax.EncoderOps
import java.nio.file.Files
import java.nio.file.Path
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.HourId
import replay.model.ReplayError
import replay.model.UnitSummary
import replay.report.Report
import scala.jdk.CollectionConverters._
import scala.util.Using

// Writes the reports of a real session over one made-up hour of the fixture agent again, and checks them against
// the report that the session wrote itself.
class ReplayReportCommandSpec extends AnyWordSpec with Matchers {

  private val ReportFiles = Seq("report.json", "report.md", "report.html", "gaps.json")

  private val dataRoot = Files.createTempDirectory("replay-report-command-spec")
  private val reportRoot = Files.createTempDirectory("replay-report-command-spec-reports")
  private val hour = HourId.parse("2026112722").toOption.get
  private val roots = Seq(
    "--agent=fixture",
    s"--dataRoot=$dataRoot",
    s"--reportRoot=$reportRoot",
    "--mock.runsPerHour=60",
    "--mock.payloadKb=1"
  )

  // The report that the session wrote when it ended.
  private lazy val first: Report = {
    Bootstrap.run(
      arguments = roots ++ Seq(s"--from=${hour.key}", s"--to=${hour.next.key}"),
      command = classOf[ReplayCommand]
    ) shouldBe Right(())
    readReport(children(reportRoot).head)
  }

  private def children(folder: Path): Vector[Path] =
    Using.resource(Files.list(folder))(_.iterator().asScala.toVector)

  private def readReport(folder: Path): Report =
    decode[Report](Files.readString(folder.resolve("report.json"))).toOption.get

  private def report(options: Seq[String]): Either[ReplayError, Unit] =
    Bootstrap.run(arguments = roots ++ options, command = classOf[ReplayReportCommand])

  // Without the time the report was written: it is the only thing that differs in a report that is written again.
  private def comparable(report: Report): Report = report.copy(createdAt = "")

  "ReplayReportCommand" should {
    "write the reports of the latest session again from what its workers left on disk" in {
      val folder = reportRoot.resolve(first.session)
      // report.json stays: it is the only place that knows the wall time of the session.
      ReportFiles.tail.foreach(name => Files.delete(folder.resolve(name)))

      report(Seq.empty) shouldBe Right(())

      ReportFiles.map(name => Files.exists(folder.resolve(name))) shouldBe Seq(true, true, true, true)
      comparable(readReport(folder)) shouldBe comparable(first)
      first.timings.wallMs should be > 0L
      // The session pulled the hour itself, and the report that is written again still says so.
      first.timings.syncMs should be > 0L
    }

    "keep an hour that failed in the report that is written again" in {
      val ownData = Files.createTempDirectory("replay-report-command-spec-failed")
      val ownReports = Files.createTempDirectory("replay-report-command-spec-failed-reports")
      val own = Seq("--agent=fixture", s"--dataRoot=$ownData", s"--reportRoot=$ownReports", "--mock.runsPerHour=60")
      Bootstrap.run(
        arguments = own ++ Seq(s"--from=${hour.key}", s"--to=${hour.next.next.key}", "--mock.payloadKb=1"),
        command = classOf[ReplayCommand]
      ) shouldBe Right(())
      val session = children(ownReports).head.getFileName.toString
      // What the scheduler leaves for an hour whose worker failed.
      val failed =
        UnitSummary.failed(hour = hour.next, reason = "the replay worker ran out of memory", expectedRuns = 60)
      Files.writeString(
        ownData.resolve("sessions").resolve(session).resolve("units").resolve(hour.next.key).resolve("unit.json"),
        failed.asJson.noSpaces
      )

      Bootstrap.run(arguments = own, command = classOf[ReplayReportCommand]) shouldBe Right(())

      readReport(ownReports.resolve(session)).hours.map(row => (row.hour, row.done, row.failure, row.runs)) shouldBe
        Vector(
          (hour.key, true, None, readReport(ownReports.resolve(session)).hours.head.runs),
          (hour.next.key, false, Some("the replay worker ran out of memory"), 60L)
        )
    }

    "report the session that is named, without a wall time when its first report is gone" in {
      val folder = reportRoot.resolve(first.session)
      children(folder).foreach(Files.delete(_))
      Files.delete(folder)

      report(Seq(s"--session=${first.session}")) shouldBe Right(())

      ReportFiles.map(name => Files.exists(folder.resolve(name))) shouldBe Seq(true, true, true, true)
      comparable(readReport(folder)) shouldBe
        comparable(first).copy(timings = comparable(first).timings.copy(wallMs = 0L))
    }

    "refuse a session that it cannot read" in {
      val missing = dataRoot.resolve("sessions").resolve("20200101-000000-0000").resolve("session.json")

      // Nothing is resumed here, so this is a set-up error and not a refused resume.
      report(Seq("--session=20200101-000000-0000")) shouldBe Left(
        ReplayError.Setup(s"session '20200101-000000-0000' cannot be read: java.nio.file.NoSuchFileException: $missing")
      )
    }

    "refuse to report when there is no session yet" in {
      Bootstrap.run(
        arguments = Seq(
          "--agent=fixture",
          s"--dataRoot=${Files.createTempDirectory("replay-report-command-spec-empty")}",
          s"--reportRoot=$reportRoot"
        ),
        command = classOf[ReplayReportCommand]
      ) shouldBe Left(ReplayError.Setup("there is no earlier session of agent 'fixture'"))
    }
  }
}

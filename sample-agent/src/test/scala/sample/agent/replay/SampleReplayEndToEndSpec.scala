package sample.agent.replay

import com.typesafe.config.ConfigFactory
import io.circe.jawn.decode
import java.nio.file.Files
import java.nio.file.Path
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.cli.Bootstrap
import replay.cli.ReplayCleanCommand
import replay.cli.ReplayCommand
import replay.cli.ReplayCompareCommand
import replay.cli.ReplayProbeCommand
import replay.cli.ReplayReportCommand
import replay.cli.ReplayRunCommand
import replay.cli.ReplaySyncCommand
import replay.config.ReplayOptions
import replay.config.ReplaySettings
import replay.mock.SyntheticRunSource
import replay.model.HourId
import replay.model.ReasonKind
import replay.model.ReplayError
import replay.model.Verdict
import replay.report.Report
import replay.session.SessionComparison
import sample.agent.replay.synthetic.SampleSyntheticAgent
import scala.jdk.CollectionConverters._
import scala.util.Using

// Replays one synthetic hour through the whole pipeline (worker JVMs included) and checks the report
// against what the generator knows it planted.
class SampleReplayEndToEndSpec extends AnyWordSpec with Matchers {

  private val dataRoot = Files.createTempDirectory("replay-e2e")
  // Reports are written next to the code. The spec gives them a folder of its own, as -Preplay.reportRoot does.
  private val reportRoot = Files.createTempDirectory("replay-e2e-reports")
  private val hour = HourId.parse("2026112722").toOption.get
  private val arguments = Seq(
    "--agent=sample",
    s"--from=${hour.key}",
    s"--to=${hour.next.key}",
    s"--dataRoot=$dataRoot",
    s"--reportRoot=$reportRoot",
    "--workers=2",
    "--runTimeLimitMs=400",
    "--mock.runsPerHour=1500",
    "--mock.payloadKb=6"
  )
  private val settings = ReplayOptions
    .parse(arguments)
    .flatMap(options => ReplaySettings.load(options = options, adapterSettings = ConfigFactory.empty()))
    .toOption
    .get

  // What the generator planted: the scenario and the correct verdict of every run of the hour.
  private val planted = {
    val agent = new SampleSyntheticAgent
    (0 until SyntheticRunSource.runsIn(hour = hour, replaySettings = settings)).toVector.map { index =>
      agent.run(
        runId = SyntheticRunSource.runId(hour = hour, index = index),
        hour = hour,
        random = SyntheticRunSource.randomFor(hour = hour, index = index, replaySettings = settings),
        payloadKb = settings.mock.payloadKb
      )
    }
  }

  private def readReport(directory: Path): Report =
    decode[Report](Files.readString(directory.resolve("report.json"))).toOption.get

  // The reports of the replay sessions, in the order they were written. Session ids of the same second would
  // sort by chance.
  private def reports: Vector[Path] =
    Using.resource(Files.list(dataRoot.resolve("sessions")))(_.iterator().asScala.toVector)
      .filter(_.getFileName.toString.head.isDigit)
      .map(session => reportRoot.resolve(session.getFileName.toString))
      .sortBy(readReport(_).createdAt)

  private def runsOf(report: Report, kind: ReasonKind, reason: String): Long =
    report.groups.filter(group => group.reasonKind == kind && group.reason == reason).map(_.runs).sum

  "The replay pipeline" should {
    "give every recorded run of a synthetic hour the verdict the generator expects" in {
      Bootstrap.run(arguments = arguments, command = classOf[ReplayCommand]) shouldBe Right(())

      val report = readReport(reports.last)
      val expected = planted.groupMapReduce(_.expectedVerdict.name)(_ => 1L)(_ + _)

      report.totals.runs shouldBe planted.size
      report.totals.verdicts shouldBe expected
      Verdict.all.map(_.name).toSet should contain allElementsOf expected.keySet
      report.hours.map(hourRow => (hourRow.hour, hourRow.done, hourRow.runs)) shouldBe Vector((
        hour.key,
        true,
        planted.size.toLong
      ))
    }

    "put every planted scenario into its own group, with the reason an engineer needs" in {
      val report = readReport(reports.last)
      def count(scenario: String): Long = planted.count(_.scenario == scenario).toLong

      runsOf(report, ReasonKind.OutOfScope, "test tenant 999") shouldBe count(SampleSyntheticAgent.OutOfScopeTenant)
      runsOf(report, ReasonKind.OutOfScope, "unknown state id 99") shouldBe count(SampleSyntheticAgent.UnknownStateId)
      runsOf(report, ReasonKind.MissingData, "OUTPUT row missing") shouldBe count(SampleSyntheticAgent.MissingOutputRow)
      runsOf(report, ReasonKind.Timeout, "after catalog.describe") shouldBe count(SampleSyntheticAgent.StuckHandler)
      runsOf(report, ReasonKind.NewPathError, "IllegalArgumentException after catalog.describe") shouldBe count(
        SampleSyntheticAgent.NegativeUnits
      )
      runsOf(report, ReasonKind.UnrecordedCall, "call catalog.checkStock unrecorded") shouldBe count(
        SampleSyntheticAgent.BulkOrder
      )
      runsOf(report, ReasonKind.ApprovedRules, "total-rounding") shouldBe planted.count(
        _.expectedVerdict == Verdict.ExpectedDifference
      )

      // The scenarios must really be in the data, or the checks above would pass on zeros.
      Seq(
        SampleSyntheticAgent.OutOfScopeTenant,
        SampleSyntheticAgent.MissingOutputRow,
        SampleSyntheticAgent.NegativeUnits,
        SampleSyntheticAgent.BulkOrder
      )
        .foreach(scenario => count(scenario) should be > 0L)
    }

    "report rule hits, unused rules and a reproduce command, and stay self-contained" in {
      val directory = reports.last
      val report = readReport(directory)

      report.rules.map(rule => rule.id -> (rule.hits > 0)) shouldBe Vector(
        "updated-at" -> true,
        "trace-id" -> true,
        "total-rounding" -> true,
        "rejected-history" -> false,
        "account-ref" -> false
      )
      report.rules.find(_.id == "rejected-history").map(_.proposedHits > 0) shouldBe Some(true)
      report.groups.foreach(group =>
        group.reproduce should startWith(
          s"./gradlew replayRun -Preplay.agent=sample -Preplay.hour=${hour.key} -Preplay.runIds=r-"
        )
      )
      report.coverage.verdict shouldBe "no verdict"

      val page = Files.readString(directory.resolve("report.html"))
      page should include(report.session)
      page should not include "/*REPORT_JSON*/"
      // The six views of the page.
      Seq("overview", "groups", "rules", "coverage", "resources", "hours").foreach(view =>
        page should include(s"""id="view-$view"""")
      )
      page should not include "http://"
      page should not include "https://"
      Files.readString(directory.resolve("report.md")) should include("## Verdicts")
    }

    "list the lines of the new path that no recorded run reached" in {
      val directory = reports.last
      val coverage = readReport(directory).coverage

      // Real gaps of the sample handler: a catalog error and the step after the stock check never happen in the
      // recordings, and the output mapper always finds a decision. Nothing the compiler generated is listed.
      coverage.gaps.map(gap => (gap.className, gap.kind)) shouldBe Vector(
        ("sample.agent.task.AllocationHandler", "partly run"),
        ("sample.agent.task.AllocationHandler", "partly run"),
        ("sample.agent.task.AllocationOutputMapper", "partly run")
      )
      (coverage.measured, coverage.classes, coverage.gapCount, coverage.lines - coverage.coveredLines) shouldBe ((
        true,
        4,
        3,
        3
      ))
      coverage.verdict shouldBe "no verdict"
      coverage.why shouldBe Vector("the window is 0 full days, at least 3 are needed")
      Files.exists(directory.resolve("gaps.json")) shouldBe true
    }

    "show the source of the new path with every line marked as covered, partly run or never run" in {
      val directory = reports.last
      val files = readReport(directory).coverage.files
      val handler = files.find(_.path == "sample/agent/task/AllocationHandler.scala").get
      val source = Files.readAllLines(
        Path.of("src/main/scala/sample/agent/task/AllocationHandler.scala")
      ).asScala.toVector

      files.map(_.path) shouldBe Vector(
        "sample/agent/pricing/PriceCalculator.scala",
        "sample/agent/task/AllocationHandler.scala",
        "sample/agent/task/AllocationInputMapper.scala",
        "sample/agent/task/AllocationOutputMapper.scala"
      )
      handler.source shouldBe source
      // The two gaps of the handler are the lines the gap list names. Every other line with code was run.
      (handler.partlyRun.size, handler.neverRun, handler.lines - handler.coveredLines) shouldBe ((2, Vector.empty, 2))
      handler.partlyRun.map(line => source(line - 1).trim) shouldBe Vector(
        "case Left(_) => Future.successful(waiting(item))",
        "catalogClient.checkStock(item.itemCode).flatMap(_ => reserve(item = item, entry = entry))"
      )
      (handler.covered ++ handler.partlyRun).foreach(line => source(line - 1).trim should not be empty)

      // S1: the report is next to the code, and nothing of it is left under the data root.
      directory.getParent shouldBe reportRoot
      Files.exists(dataRoot.resolve("sessions").resolve(directory.getFileName).resolve("report")) shouldBe false
      Files.readString(directory.resolve("report.html")) should include("AllocationHandler.scala")
      Files.readString(directory.resolve("report.md")) should include(
        "| sample/agent/task/AllocationHandler.scala |"
      )
    }

    "record heap, process memory and disk use over the session" in {
      val resources = readReport(reports.last).resources

      resources.series.map(_.key) shouldBe Vector("processMb", "schedulerHeapMb", "workerHeapMb", "diskMb")
      resources.series.map(series => series.points.nonEmpty && series.peak > 0) shouldBe Vector(true, true, true, true)
      Files.readString(
        dataRoot.resolve("sessions").resolve(reports.last.getFileName).resolve("resources.csv")
      ) should startWith(
        "epochMs,schedulerHeapMb,processMb,jvms,diskMb"
      )
    }

    "keep nothing half-built and no raw rows on disk" in {
      val files = Using.resource(Files.walk(dataRoot))(_.iterator().asScala.filter(Files.isRegularFile(_)).toVector)

      Using.resource(Files.walk(dataRoot.resolve("staging")))(
        _.iterator().asScala.count(Files.isRegularFile(_))
      ) shouldBe 0
      files.map(_.getFileName.toString).filter(_.startsWith("runs.")).toSet shouldBe Set("runs.jsonl.gz", "runs.idx")
    }

    "replay a second session from the local store without pulling anything" in {
      Bootstrap.run(arguments = arguments, command = classOf[ReplayCommand]) shouldBe Right(())

      val Vector(first, second) = reports.map(readReport)
      second.totals shouldBe first.totals
      second.groups.map(group => (group.reason, group.runs)) shouldBe first.groups.map(group =>
        (group.reason, group.runs)
      )
      first.timings.syncMs should be > 0L
      second.timings.syncMs shouldBe 0L
    }

    "compare two sessions run by run" in {
      val Vector(first, second) = reports.map(readReport)
      val compare =
        Seq(
          "--agent=sample",
          s"--base=${first.session}",
          s"--head=${second.session}",
          s"--dataRoot=$dataRoot",
          s"--reportRoot=$reportRoot"
        )

      Bootstrap.run(arguments = compare, command = classOf[ReplayCompareCommand]) shouldBe Right(())

      val file = reports.last.resolve(s"compare-with-${first.session}.json")
      decode[SessionComparison](Files.readString(file)) shouldBe Right(
        SessionComparison(
          base = first.session,
          head = second.session,
          inBoth = planted.size.toLong,
          same = planted.size.toLong,
          fixed = 0,
          broken = 0,
          moved = 0,
          onlyInBase = 0,
          onlyInHead = 0,
          examples = Vector.empty
        )
      )
    }

    "replay only the runs that were not a Match in an earlier session" in {
      Bootstrap.run(arguments = arguments :+ "--runsOf=latest", command = classOf[ReplayCommand]) shouldBe Right(())

      val report = readReport(reports.last)
      val expected =
        planted.filterNot(_.expectedVerdict == Verdict.Match).groupMapReduce(_.expectedVerdict.name)(_ => 1L)(_ + _)
      report.totals.verdicts shouldBe expected
      report.totals.runs shouldBe expected.values.sum
    }

    "reproduce single runs by id from the local store" in {
      val example = readReport(reports.last).groups.find(_.reasonKind == ReasonKind.UnrecordedCall).flatMap(
        _.examples.headOption
      ).get
      val reproduce =
        Seq(
          "--agent=sample",
          s"--hour=${example.hour}",
          s"--runIds=${example.runId}",
          s"--dataRoot=$dataRoot",
          s"--reportRoot=$reportRoot"
        )

      Bootstrap.run(arguments = reproduce, command = classOf[ReplayRunCommand]) shouldBe Right(())
    }

    "write the reports of a session again without replaying" in {
      val directory = reports.head
      val before = readReport(directory)
      Files.delete(directory.resolve("report.html"))
      val again =
        Seq("--agent=sample", s"--session=${before.session}", s"--dataRoot=$dataRoot", s"--reportRoot=$reportRoot")

      Bootstrap.run(arguments = again, command = classOf[ReplayReportCommand]) shouldBe Right(())

      val after = readReport(directory)
      Files.exists(directory.resolve("report.html")) shouldBe true
      (after.totals, after.groups.map(_.runs), after.coverage.gapCount, after.timings.wallMs) shouldBe
        ((before.totals, before.groups.map(_.runs), before.coverage.gapCount, before.timings.wallMs))
    }

    "fill the store for another hour without replaying it" in {
      val sessions = reports.size
      val next = hour.next
      val sync = Seq(
        "--agent=sample",
        s"--from=${next.key}",
        s"--to=${next.next.key}",
        s"--dataRoot=$dataRoot",
        s"--reportRoot=$reportRoot",
        "--mock.runsPerHour=1500",
        "--mock.payloadKb=6"
      )

      Bootstrap.run(arguments = sync, command = classOf[ReplaySyncCommand]) shouldBe Right(())

      val pack = dataRoot.resolve("store").resolve("sample").resolve(next.datadate).resolve(f"${next.hour}%02d")
      Files.exists(pack.resolve("manifest.json")) shouldBe true
      reports.size shouldBe sessions
    }

    "measure how the fetch time depends on the batch size" in {
      val probe = Seq(
        "--agent=sample",
        s"--hour=${hour.key}",
        "--batchSizes=100,300",
        s"--dataRoot=$dataRoot",
        s"--reportRoot=$reportRoot",
        "--mock.runsPerHour=1500",
        "--mock.payloadKb=6"
      )

      Bootstrap.run(arguments = probe, command = classOf[ReplayProbeCommand]) shouldBe Right(())
    }

    "delete one session on request, and never a folder outside the sessions" in {
      val report = reports.last
      val session = dataRoot.resolve("sessions").resolve(report.getFileName)
      val clean =
        Seq("--agent=sample", s"--session=${report.getFileName}", s"--dataRoot=$dataRoot", s"--reportRoot=$reportRoot")

      Bootstrap.run(arguments = clean, command = classOf[ReplayCleanCommand]) shouldBe Right(())
      Vector(session, report).map(Files.exists(_)) shouldBe Vector(false, false)

      Bootstrap.run(
        arguments = Seq("--agent=sample", "--session=../store", s"--dataRoot=$dataRoot", s"--reportRoot=$reportRoot"),
        command = classOf[ReplayCleanCommand]
      ) shouldBe Left(ReplayError.Setup("'../store' is not a session id"))
      Files.exists(dataRoot.resolve("store")) shouldBe true
    }

    "refuse to resume after the fact that a session does not exist" in {
      Bootstrap.run(
        arguments =
          Seq("--agent=sample", "--resume=20200101-000000-0000", s"--dataRoot=$dataRoot", s"--reportRoot=$reportRoot"),
        command = classOf[ReplayCommand]
      ) match {
        case Left(error: ReplayError.ResumeRefused) =>
          error.message should startWith("session '20200101-000000-0000' cannot be read")
        case other => fail(s"expected a refused resume, got $other")
      }
    }
  }
}

package replay.cli

import com.typesafe.config.ConfigFactory
import io.circe.jawn.decode
import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Level
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestLog
import replay.config.ReplayOptions
import replay.config.ReplaySettings
import replay.fixture.FixtureSyntheticAgent
import replay.mock.SyntheticRunSource
import replay.model.HourId
import replay.model.ReasonKind
import replay.model.ReplayError
import replay.model.Verdict
import replay.report.Report
import replay.session.ProgressReporter
import scala.jdk.CollectionConverters._
import scala.util.Using

// Runs the whole pipeline, worker JVMs included, on one made-up hour of the fixture agent, and checks the report
// against what the generator planted.
class ReplayCommandSpec extends AnyWordSpec with Matchers {

  private val dataRoot = Files.createTempDirectory("replay-command-spec")
  private val reportRoot = Files.createTempDirectory("replay-command-spec-reports")
  private val hour = HourId.parse("2026112722").toOption.get
  private val arguments = Seq(
    "--agent=fixture",
    s"--from=${hour.key}",
    s"--to=${hour.next.key}",
    s"--dataRoot=$dataRoot",
    s"--reportRoot=$reportRoot",
    "--workers=2",
    "--mock.runsPerHour=400",
    "--mock.payloadKb=1"
  )
  private val settings = ReplayOptions
    .parse(arguments)
    .flatMap(options => ReplaySettings.load(options = options, adapterSettings = ConfigFactory.empty()))
    .toOption
    .get

  // What the generator planted: the scenario and the correct verdict of every run of the hour.
  private val planted = {
    val agent = new FixtureSyntheticAgent
    (0 until SyntheticRunSource.runsIn(hour = hour, replaySettings = settings)).toVector.map { index =>
      agent.run(
        runId = SyntheticRunSource.runId(hour = hour, index = index),
        hour = hour,
        random = SyntheticRunSource.randomFor(hour = hour, index = index, replaySettings = settings),
        payloadKb = settings.mock.payloadKb
      )
    }
  }

  private val SessionLine = """\d\d:\d\d:\d\d INFO    (.*)""".r

  private def readReport(directory: Path): Report =
    decode[Report](Files.readString(directory.resolve("report.json"))).toOption.get

  // In the order they were written. Session ids of the same second would sort by chance.
  private def reports: Vector[Path] =
    Using.resource(Files.list(reportRoot))(_.iterator().asScala.toVector).sortBy(readReport(_).createdAt)

  "ReplayCommand" should {
    "give every recorded run of a made-up hour the verdict the generator expects" in {
      Bootstrap.run(arguments = arguments, command = classOf[ReplayCommand]) shouldBe Right(())

      val report = readReport(reports.last)
      report.totals.runs shouldBe planted.size
      report.totals.verdicts shouldBe planted.groupMapReduce(_.expectedVerdict.name)(_ => 1L)(_ + _)
      report.hours.map(row => (row.hour, row.done, row.runs)) shouldBe Vector((hour.key, true, planted.size.toLong))
    }

    "keep the lines of the session in a file of its folder, from the first to the last, as the console prints them" in {
      val logged = Using.resource(Files.list(dataRoot.resolve("sessions"))) { sessions =>
        sessions.iterator().asScala.toVector.flatMap { folder =>
          Files.readAllLines(folder.resolve("console.log")).asScala
        }
      }
      // "22:15:04 INFO    result      400 recorded runs": the time, the level, then what the tool says.
      val told = logged.collect { case SessionLine(said) => said.take(12) }
      val progress = Set("pulling     ", "in flight   ", "replaying   ")

      told.size shouldBe logged.size
      // The session was not started through Gradle, so it prints its lines, and says how to get the live panel.
      told.filterNot(progress) shouldBe Vector(
        "replay      ",
        "pre-checks  ",
        "store       ",
        "live panel  ",
        s"hour ${hour.key}".take(12),
        s"hour ${hour.key}".take(12),
        "result      ",
        "groups      ",
        "coverage    ",
        "peak        ",
        "time        ",
        "report      "
      )
    }

    "put every planted scenario into its own group, with the reason an engineer needs" in {
      val report = readReport(reports.last)
      def count(scenario: String): Long = planted.count(_.scenario == scenario).toLong

      report.groups.map(group => (group.verdict, group.reasonKind, group.reason, group.runs)).toSet shouldBe Set(
        (Verdict.CouldntReplay, ReasonKind.MissingData, "OUTPUT row missing", count(FixtureSyntheticAgent.LostOutput)),
        (Verdict.Mismatch, ReasonKind.Difference, "state /total changed", count(FixtureSyntheticAgent.Bulk))
      )
      // The scenarios must really be in the data, or the check above would pass on zeros.
      Seq(FixtureSyntheticAgent.LostOutput, FixtureSyntheticAgent.Bulk).foreach(scenario =>
        count(scenario) should be > 0L
      )
      report.groups.foreach(group =>
        group.reproduce should startWith(
          s"./gradlew replayRun -Preplay.agent=fixture -Preplay.hour=${hour.key} -Preplay.runIds=r-"
        )
      )
    }

    "show which lines of the new path no recorded run reached, in the source itself" in {
      val coverage = readReport(reports.last).coverage
      val source = Files.readAllLines(Path.of("src/test/scala/replay/fixture/PricingAgent.scala")).asScala.toVector
      def text(lines: Vector[Int]): Vector[String] = lines.map(line => source(line - 1).trim)

      // No recorded quote ever failed, and the output mapper always finds its line.
      coverage.files.map(file => (file.path, file.source, text(file.partlyRun), text(file.neverRun))) shouldBe Vector((
        "replay/fixture/PricingAgent.scala",
        source,
        Vector(
          "case Right(quote) =>",
          "priced.get(line.workItemId).fold(line)(result => line.copy(total = result.total, status = result.status))"
        ),
        Vector("case Left(_) => PricedLine(workItemId = line.workItemId, total = None, status = OrderLine.Rejected)")
      ))
      (coverage.measured, coverage.classes, coverage.gapCount, coverage.verdict) shouldBe ((true, 3, 3, "no verdict"))
      Files.exists(reports.last.resolve("gaps.json")) shouldBe true
    }

    "write a page that needs no network, and the Markdown report" in {
      val page = Files.readString(reports.last.resolve("report.html"))

      page should include(readReport(reports.last).session)
      page should not include "/*REPORT_JSON*/"
      page should not include "http://"
      page should not include "https://"
      Files.readString(reports.last.resolve("report.md")) should include("## Verdicts")
    }

    "replay a second session from the local store without pulling anything" in {
      Bootstrap.run(arguments = arguments, command = classOf[ReplayCommand]) shouldBe Right(())

      val Vector(first, second) = reports.map(readReport)
      (second.totals, second.groups.map(group => (group.reason, group.runs))) shouldBe
        ((first.totals, first.groups.map(group => (group.reason, group.runs))))
      first.timings.syncMs should be > 0L
      second.timings.syncMs shouldBe 0L
    }

    "keep nothing half-built and no raw rows on disk" in {
      val files = Using.resource(Files.walk(dataRoot))(_.iterator().asScala.filter(Files.isRegularFile(_)).toVector)

      Using.resource(Files.walk(dataRoot.resolve("staging")))(
        _.iterator().asScala.count(Files.isRegularFile(_))
      ) shouldBe 0
      files.map(_.getFileName.toString).filter(_.startsWith("runs.")).toSet shouldBe Set("runs.jsonl.gz", "runs.idx")
    }

    "show the progress of a session: the pull while it runs, and the line of every hour" in {
      // A window and a store of its own, and a stand-in warehouse that takes real time: 60 ms for every run.
      // Progress is read every second.
      val ownRoot = Files.createTempDirectory("replay-command-spec-progress")
      val first = HourId.parse("2026112709").toOption.get
      val hours = Vector(first, first.next)

      val (ended, lines) = TestLog.of(classOf[ProgressReporter]) {
        Bootstrap.run(
          arguments = Seq(
            "--agent=fixture",
            s"--dataRoot=$ownRoot",
            s"--reportRoot=$reportRoot",
            s"--from=${first.key}",
            s"--to=${first.next.next.key}",
            "--workers=2",
            "--mock.runsPerHour=60",
            "--mock.payloadKb=1",
            "--batchSize=8",
            "--warehouseQueries=2",
            "--progressSeconds=1",
            "--progress.workerIntervalMs=100",
            "--mock.sourceModel.timeScale=1",
            "--mock.sourceModel.fixedMs=100",
            "--mock.sourceModel.perRunMs=60",
            "--mock.sourceModel.countMs=1"
          ),
          command = classOf[ReplayCommand]
        )
      }
      val text = lines.map(_._2)
      def position(start: String): Int = text.indexWhere(_.startsWith(start))
      def counters(word: String): Set[String] =
        text.filter(_.contains(s" $word (")).map(_.dropWhile(_ != '(').takeWhile(_ != ')')).toSet

      ended shouldBe Right(())
      lines.map(_._1).toSet shouldBe Set(Level.INFO)
      text.map(_.take(12)).toSet should contain allOf ("pulling     ", "in flight   ")
      counters("pulled") shouldBe Set("(1/2", "(2/2")
      counters("done") shouldBe Set("(1/2", "(2/2")
      // Every hour is pulled first and replayed after that.
      hours.map(hour => position(s"hour ${hour.key} pulled (") >= 0) shouldBe Vector(true, true)
      hours.map { hour =>
        position(s"hour ${hour.key} pulled (") < position(s"hour ${hour.key} done (")
      } shouldBe Vector(true, true)
      // The session was not started through Gradle, so it draws no panel, and says first how to get one.
      text.head shouldBe "live panel  start with ./gradlew -q --console=plain to see this session on one screen"
    }

    "refuse to resume a session that does not exist" in {
      Bootstrap.run(
        arguments = Seq(
          "--agent=fixture",
          "--resume=20200101-000000-0000",
          s"--dataRoot=$dataRoot",
          s"--reportRoot=$reportRoot"
        ),
        command = classOf[ReplayCommand]
      ) match {
        case Left(error: ReplayError.ResumeRefused) =>
          error.message should startWith("session '20200101-000000-0000' cannot be read")
        case other => fail(s"expected a refused resume, got $other")
      }
    }
  }
}

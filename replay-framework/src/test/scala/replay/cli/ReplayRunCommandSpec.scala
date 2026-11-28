package replay.cli

import io.circe.jawn.decode
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.fixture.FixtureSyntheticAgent
import replay.mock.SyntheticRunSource
import replay.model.DifferenceKind
import replay.model.HourId
import replay.model.Reason
import replay.model.ReasonKind
import replay.model.ReplayError
import replay.model.RunResult
import replay.model.Verdict
import replay.store.PackManifest
import scala.io.Source
import scala.jdk.CollectionConverters._
import scala.util.Using

// Reproduces made-up runs of the fixture agent by id, in this JVM, and checks each result against the generator.
class ReplayRunCommandSpec extends AnyWordSpec with Matchers {

  private val dataRoot = Files.createTempDirectory("replay-run-command-spec")
  private val reportRoot = Files.createTempDirectory("replay-run-command-spec-reports")
  private val sessions = dataRoot.resolve("sessions")
  private val stored = HourId.parse("2026112722").toOption.get
  private val notStored = stored.next
  private val settings = TestSettings.load(Map("mock.runsPerHour" -> "100", "mock.payloadKb" -> "1"))
  private val roots = Seq(
    "--agent=fixture",
    s"--dataRoot=$dataRoot",
    s"--reportRoot=$reportRoot",
    "--mock.runsPerHour=100",
    "--mock.payloadKb=1"
  )

  // What matters of a result: everything but its timing and the values that differ.
  private case class Outcome(
      runId: String,
      verdict: Verdict,
      reason: Reason,
      differences: Vector[(String, DifferenceKind)]
  )

  private lazy val storeFilled: Either[ReplayError, Unit] = Bootstrap.run(
    arguments = roots ++ Seq(s"--from=${stored.key}", s"--to=${stored.next.key}"),
    command = classOf[ReplaySyncCommand]
  )

  // The id of the first run of the hour in which the generator planted this scenario.
  private def firstRun(hour: HourId, scenario: String): String = {
    val agent = new FixtureSyntheticAgent
    (0 until SyntheticRunSource.runsIn(hour = hour, replaySettings = settings))
      .find { index =>
        agent.run(
          runId = SyntheticRunSource.runId(hour = hour, index = index),
          hour = hour,
          random = SyntheticRunSource.randomFor(hour = hour, index = index, replaySettings = settings),
          payloadKb = settings.mock.payloadKb
        ).scenario == scenario
      }
      .map(index => SyntheticRunSource.runId(hour = hour, index = index))
      .get
  }

  private def runSessions: Set[Path] =
    if (Files.isDirectory(sessions))
      Using.resource(Files.list(sessions))(_.iterator().asScala.filter(_.getFileName.toString.startsWith("run-")).toSet)
    else Set.empty

  // Runs the command, and gives the folder that it made for its results.
  private def replayRun(hour: HourId, runIds: String): Path = {
    val before = runSessions
    Bootstrap.run(
      arguments = roots ++ Seq(s"--hour=${hour.key}", s"--runIds=$runIds"),
      command = classOf[ReplayRunCommand]
    ) shouldBe Right(())
    (runSessions -- before).head
  }

  private def results(session: Path, hour: HourId): Vector[RunResult] =
    Using.resource(
      Source.fromInputStream(
        new GZIPInputStream(
          Files.newInputStream(session.resolve("units").resolve(hour.key).resolve("results.jsonl.gz"))
        ),
        "UTF-8"
      )
    )(_.getLines().map(line => decode[RunResult](line).toOption.get).toVector)

  private def outcome(result: RunResult): Outcome =
    Outcome(
      runId = result.runId,
      verdict = result.verdict,
      reason = result.reason,
      differences = result.differences.map(found => found.path -> found.kind)
    )

  // The first run of the hour with this scenario, and what a correct replay says about it.
  private def planted(hour: HourId, scenario: String): Outcome = {
    val runId = firstRun(hour = hour, scenario = scenario)
    scenario match {
      case FixtureSyntheticAgent.Bulk =>
        Outcome(
          runId = runId,
          verdict = Verdict.Mismatch,
          reason = Reason(kind = ReasonKind.Difference, detail = "state /total changed"),
          differences = Vector("/total" -> DifferenceKind.Changed)
        )
      case FixtureSyntheticAgent.LostOutput =>
        Outcome(
          runId = runId,
          verdict = Verdict.CouldntReplay,
          reason = Reason(kind = ReasonKind.MissingData, detail = "OUTPUT row missing"),
          differences = Vector.empty
        )
      case _ => Outcome(runId = runId, verdict = Verdict.Match, reason = Reason.none, differences = Vector.empty)
    }
  }

  "ReplayRunCommand" should {
    "reproduce runs from the local store by id, each with the verdict the generator expects" in {
      storeFilled shouldBe Right(())
      val wanted = Vector(FixtureSyntheticAgent.Plain, FixtureSyntheticAgent.Bulk, FixtureSyntheticAgent.LostOutput)
        .map(scenario => planted(hour = stored, scenario = scenario))

      // The list may hold blanks and empty entries.
      val session = replayRun(hour = stored, runIds = wanted.map(_.runId).mkString(" , ") + ",,")

      results(session = session, hour = stored).map(outcome) shouldBe wanted.sortBy(_.runId)
      Files.exists(session.resolve("adhoc-pack")) shouldBe false
    }

    "leave out a run id that the hour does not hold" in {
      storeFilled shouldBe Right(())
      val known = planted(hour = stored, scenario = FixtureSyntheticAgent.Plain)

      val session = replayRun(hour = stored, runIds = s"${known.runId},r-${stored.key}-999999")

      results(session = session, hour = stored).map(outcome) shouldBe Vector(known)
    }

    "fetch the runs by id when the hour is not in the local store, and keep them out of the store" in {
      val wanted = Vector(FixtureSyntheticAgent.Plain, FixtureSyntheticAgent.Bulk)
        .map(scenario => planted(hour = notStored, scenario = scenario))

      val session = replayRun(hour = notStored, runIds = wanted.map(_.runId).mkString(","))

      results(session = session, hour = notStored).map(outcome) shouldBe wanted
      decode[PackManifest](
        Files.readString(session.resolve("adhoc-pack").resolve(notStored.key).resolve("manifest.json"))
      ).map(manifest => (manifest.agent, manifest.hour, manifest.runs)) shouldBe Right(("fixture", notStored.key, 2L))
      Files.exists(dataRoot.resolve("store").resolve("fixture").resolve("20261127").resolve("23")) shouldBe false
      // R15: what the fetch built in staging is gone.
      Files.exists(dataRoot.resolve("staging").resolve(session.getFileName.toString)) shouldBe false
    }

    "hand back the error of the warehouse when the runs cannot be fetched" in {
      Bootstrap.run(
        arguments = roots ++ Seq(
          s"--hour=${notStored.key}",
          s"--runIds=r-${notStored.key}-000001",
          "--mock.sourceModel.maxConcurrentQueries=0"
        ),
        command = classOf[ReplayRunCommand]
      ) shouldBe Left(ReplayError.Io("stand-in warehouse refused the query: 1 concurrent queries, the cap is 0"))
    }

    "refuse to start without an hour and run ids that it can read" in {
      def run(options: Seq[String]): Either[ReplayError, Unit] =
        Bootstrap.run(arguments = roots ++ options, command = classOf[ReplayRunCommand])

      run(Seq.empty) shouldBe Left(ReplayError.Setup("missing option -Preplay.hour=..."))
      run(Seq("--hour=tonight", "--runIds=r-1")) shouldBe Left(
        ReplayError.Setup("'tonight' is not an hour (expected yyyyMMddHH)")
      )
      run(Seq(s"--hour=${stored.key}")) shouldBe Left(ReplayError.Setup("missing option -Preplay.runIds=..."))
    }
  }
}

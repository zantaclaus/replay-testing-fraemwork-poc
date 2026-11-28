package replay.cli

import io.circe.jawn.decode
import java.nio.file.Files
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.config.ReplayOptions
import replay.fixture.FixtureSyntheticAgent
import replay.mock.SyntheticRunSource
import replay.model.HourId
import replay.model.ReplayError
import replay.model.Verdict
import replay.precheck.Prechecks
import replay.session.SessionComparer
import replay.session.SessionComparison
import replay.session.SessionStore
import replay.store.DataLayout
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters._
import scala.util.Using

// Compares two real sessions over one made-up hour of the fixture agent: the first replays every run, the second
// is the middle loop after it and replays only the runs that were not a Match.
class ReplayCompareCommandSpec extends AnyWordSpec with Matchers {

  private val dataRoot = Files.createTempDirectory("replay-compare-command-spec")
  private val reportRoot = Files.createTempDirectory("replay-compare-command-spec-reports")
  private val hour = HourId.parse("2026112722").toOption.get
  private val settings = TestSettings.load(Map("mock.runsPerHour" -> "60", "mock.payloadKb" -> "1"))
  private val roots = Seq(
    "--agent=fixture",
    s"--dataRoot=$dataRoot",
    s"--reportRoot=$reportRoot",
    "--mock.runsPerHour=60",
    "--mock.payloadKb=1"
  )

  private case class Sessions(
      full: String,
      notMatchOnly: String
  )

  // What the generator planted: the correct verdict of every run of the hour.
  private val verdicts = {
    val agent = new FixtureSyntheticAgent
    (0 until SyntheticRunSource.runsIn(hour = hour, replaySettings = settings)).toVector.map { index =>
      agent.run(
        runId = SyntheticRunSource.runId(hour = hour, index = index),
        hour = hour,
        random = SyntheticRunSource.randomFor(hour = hour, index = index, replaySettings = settings),
        payloadKb = settings.mock.payloadKb
      ).expectedVerdict
    }
  }
  private val all = verdicts.size.toLong
  private val notMatch = verdicts.count(_ != Verdict.Match).toLong

  private lazy val sessions: Sessions = {
    Bootstrap.run(
      arguments = roots ++ Seq(s"--from=${hour.key}", s"--to=${hour.next.key}"),
      command = classOf[ReplayCommand]
    ) shouldBe Right(())
    Bootstrap.run(arguments = roots :+ "--runsOf=latest", command = classOf[ReplayCommand]) shouldBe Right(())
    // Two ids of the same second sort by chance, so the list of wanted runs tells the sessions apart.
    val (Vector(notMatchOnly), Vector(full)) =
      Using.resource(Files.list(dataRoot.resolve("sessions")))(_.iterator().asScala.toVector).partition { session =>
        Files.exists(session.resolve("units").resolve(hour.key).resolve("wanted-runs.txt"))
      }
    Sessions(full = full.getFileName.toString, notMatchOnly = notMatchOnly.getFileName.toString)
  }

  private def compare(options: Seq[String]): Either[ReplayError, Unit] =
    Bootstrap.run(arguments = roots ++ options, command = classOf[ReplayCompareCommand])

  private def written(base: String, head: String): Option[SessionComparison] =
    decode[SessionComparison](Files.readString(reportRoot.resolve(head).resolve(s"compare-with-$base.json"))).toOption

  "ReplayCompareCommand" should {
    "write what changed from the base session to the head session into the report folder of the head" in {
      val Sessions(full, notMatchOnly) = sessions

      compare(Seq(s"--base=$full", s"--head=$notMatchOnly")) shouldBe Right(())

      written(base = full, head = notMatchOnly) shouldBe Some(
        SessionComparison(
          base = full,
          head = notMatchOnly,
          inBoth = notMatch,
          same = notMatch,
          fixed = 0,
          broken = 0,
          moved = 0,
          onlyInBase = all - notMatch,
          onlyInHead = 0,
          examples = Vector.empty
        )
      )
      // Both kinds of run must really be in the data, or the check above would pass on zeros.
      Seq(notMatch, all - notMatch).foreach(_ should be > 0L)
    }

    "count the runs that only the head session replayed" in {
      val Sessions(full, notMatchOnly) = sessions

      compare(Seq(s"--base=$notMatchOnly", s"--head=$full")) shouldBe Right(())

      written(base = notMatchOnly, head = full) shouldBe Some(
        SessionComparison(
          base = notMatchOnly,
          head = full,
          inBoth = notMatch,
          same = notMatch,
          fixed = 0,
          broken = 0,
          moved = 0,
          onlyInBase = 0,
          onlyInHead = all - notMatch,
          examples = Vector.empty
        )
      )
    }

    "read 'latest' as the session with the newest id" in {
      val newest = Vector(sessions.full, sessions.notMatchOnly).max
      val runs = if (newest == sessions.full) all else notMatch

      compare(Seq("--base=latest", "--head=latest")) shouldBe Right(())

      written(base = newest, head = newest) shouldBe Some(
        SessionComparison(
          base = newest,
          head = newest,
          inBoth = runs,
          same = runs,
          fixed = 0,
          broken = 0,
          moved = 0,
          onlyInBase = 0,
          onlyInHead = 0,
          examples = Vector.empty
        )
      )
    }

    "refuse to compare without a base and a head" in {
      compare(Seq.empty) shouldBe Left(ReplayError.Setup("missing option -Preplay.base=..."))
      compare(Seq(s"--base=${sessions.full}")) shouldBe Left(ReplayError.Setup("missing option -Preplay.head=..."))
    }

    "refuse a session that it cannot read" in {
      val missing = dataRoot.resolve("sessions").resolve("20200101-000000-0000").resolve("session.json")

      // Nothing is resumed here, so this is a set-up error and not a refused resume.
      compare(Seq("--base=20200101-000000-0000", s"--head=${sessions.full}")) shouldBe Left(
        ReplayError.Setup(s"session '20200101-000000-0000' cannot be read: java.nio.file.NoSuchFileException: $missing")
      )
    }

    "run the pre-checks first, and read no session when they refuse" in {
      // S1: the comparison names recorded runs and is written into the report folder.
      val refused = ReplayError.Setup("the report folder is inside the git work tree and git does not ignore it")
      val prechecks = mock(classOf[Prechecks])
      doReturn(Left(refused)).when(prechecks).storeEnvironment()
      val sessionStore = mock(classOf[SessionStore])
      val command = new ReplayCompareCommand(
        replayOptions = ReplayOptions(Map("base" -> "20261127-120000-00ff", "head" -> "latest")),
        dataLayout = mock(classOf[DataLayout]),
        prechecks = prechecks,
        sessionStore = sessionStore,
        sessionComparer = mock(classOf[SessionComparer])
      )(ExecutionContext.global)

      Await.result(awaitable = command.run().value, atMost = 10.seconds) shouldBe Left(refused)
      verifyNoInteractions(sessionStore)
    }

    "refuse 'latest' when there is no session yet" in {
      Bootstrap.run(
        arguments = Seq(
          "--agent=fixture",
          s"--dataRoot=${Files.createTempDirectory("replay-compare-command-spec-empty")}",
          s"--reportRoot=$reportRoot",
          "--base=latest",
          "--head=latest"
        ),
        command = classOf[ReplayCompareCommand]
      ) shouldBe Left(ReplayError.Setup("there is no earlier session of agent 'fixture'"))
    }
  }
}

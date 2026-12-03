package replay.replayer

import cats.syntax.traverse._
import com.google.inject.Provider
import io.circe.jawn.decode
import io.circe.syntax.EncoderOps
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.util.zip.GZIPInputStream
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.{inOrder => callOrder}
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.scalatest.Assertion
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.compare.CallComparer
import replay.compare.DifferenceRenderer
import replay.compare.JsonDiffer
import replay.compare.RuleEngine
import replay.compare.VerdictDecider
import replay.fixture.FixtureAdapter
import replay.fixture.FixtureSyntheticAgent
import replay.mock.SyntheticRun
import replay.mock.SyntheticRunSource
import replay.model.Difference
import replay.model.DifferenceKind
import replay.model.DifferenceScope
import replay.model.GroupSummary
import replay.model.HourId
import replay.model.Reason
import replay.model.ReasonKind
import replay.model.RecordedRun
import replay.model.ReplayError
import replay.model.RunRef
import replay.model.RunResult
import replay.model.UnitSummary
import replay.model.Verdict
import replay.progress.WorkerProgress
import replay.recording.CallMatcher
import replay.recording.CurrentRecording
import replay.store.DataLayout
import replay.store.GzipMembers
import replay.store.PackReader
import replay.store.PackWriter
import replay.store.SyncStats
import replay.sync.PackAssembler
import replay.wiring.EngineWiring
import scala.concurrent.ExecutionContext
import scala.io.Source
import scala.jdk.CollectionConverters._
import scala.util.Using

class HourReplaySpec extends AnyWordSpec with Matchers {

  private val hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 10)

  private def result(runId: String, verdict: Verdict, reason: Reason): RunResult =
    RunResult(
      runId = runId,
      verdict = verdict,
      reason = reason,
      differences = Vector.empty,
      ruleHits = Vector.empty,
      proposedRuleHits = Vector.empty,
      outcome = Some("Proceed"),
      micros = 0L
    )

  private def changedTotal(recorded: Int, replayed: Int, ruleId: Option[String]): Difference =
    Difference(
      scope = DifferenceScope.State,
      path = "/total",
      kind = DifferenceKind.Changed,
      recorded = Some(recorded.toString),
      replayed = Some(replayed.toString),
      ruleId = ruleId
    )

  private def runIdOf(run: SyntheticRun): String = run.taskRows.head.runId

  private val totalChanged = Reason(kind = ReasonKind.Difference, detail = "state /total changed")
  private val rounded = Reason(kind = ReasonKind.ApprovedRules, detail = "rounding")
  private val lostOutput = Reason(kind = ReasonKind.MissingData, detail = "OUTPUT row missing")

  // A replayer is told to say these, so a spec sees only what HourReplay adds: the counts, the groups, the files.
  private val said = Vector(
    result(runId = "r-1", verdict = Verdict.Match, reason = Reason.none).copy(micros = 5L),
    result(runId = "r-2", verdict = Verdict.Mismatch, reason = totalChanged).copy(
      differences = Vector(changedTotal(recorded = 540, replayed = 600, ruleId = None)),
      proposedRuleHits = Vector("bulk-discount"),
      micros = 40L
    ),
    result(runId = "r-3", verdict = Verdict.Mismatch, reason = totalChanged).copy(
      differences = Vector(changedTotal(recorded = 90, replayed = 100, ruleId = None)),
      proposedRuleHits = Vector("bulk-discount"),
      micros = 7L
    ),
    result(runId = "r-4", verdict = Verdict.ExpectedDifference, reason = rounded).copy(
      differences = Vector(changedTotal(recorded = 10, replayed = 11, ruleId = Some("rounding"))),
      ruleHits = Vector("rounding")
    ),
    result(runId = "r-5", verdict = Verdict.CouldntReplay, reason = lostOutput).copy(outcome = None),
    result(runId = "r-6", verdict = Verdict.ExpectedDifference, reason = rounded).copy(
      differences = Vector(changedTotal(recorded = 20, replayed = 21, ruleId = Some("rounding"))),
      ruleHits = Vector("rounding")
    )
  )

  private final class Fixture(examplesPerGroup: Int) {
    // The time limit is long, so a slow machine cannot turn a planted Match into a timeout.
    private val settings = TestSettings
      .load(Map("dataRoot" -> Files.createTempDirectory("replay-hour-replay-spec").toString))
      .copy(maxRunIdsPerGroup = examplesPerGroup, runTimeLimitMs = 60000L)
    private val adapter = new FixtureAdapter
    private val layout = new DataLayout(replaySettings = settings, replayAdapter = adapter)
    val pack: Path = layout.packDirectory(hour)
    val output: Path = layout.unitDirectory(session = "spec", hour = hour)
    val progress: WorkerProgress = mock(classOf[WorkerProgress])

    // The run ids and the seed of the stand-in warehouse, so the generator says which verdict every run must get.
    def planted(count: Int): Vector[SyntheticRun] = {
      val agent = new FixtureSyntheticAgent
      (0 until count).toVector.map { index =>
        agent.run(
          runId = SyntheticRunSource.runId(hour = hour, index = index),
          hour = hour,
          random = SyntheticRunSource.randomFor(hour = hour, index = index, replaySettings = settings),
          payloadKb = settings.mock.payloadKb
        )
      }
    }

    // The classes of the sync step write the pack, so HourReplay reads a real one.
    // A line that is not gzip stands for a damaged record.
    def writePack(unreadable: Vector[String], runs: Vector[SyntheticRun]): Assertion = {
      val writer = new PackWriter(dataLayout = layout, replayAdapter = adapter)
      val assembler = new PackAssembler(
        replayAdapter = adapter,
        gzipMembers = new GzipMembers(settings),
        packWriter = writer,
        workerProgress = mock(classOf[WorkerProgress])
      )
      assembler.start(hour)
      runs.foreach { run =>
        run.callRows.foreach(assembler.callRow)
        run.taskRows.foreach(assembler.taskRow)
      }
      val written = for {
        _ <- writer.start(hour = hour, session = "spec", target = pack)
        _ <- unreadable.traverse(runId =>
          writer.append(runId = runId, line = "not gzip".getBytes(StandardCharsets.UTF_8))
        )
        _ <- assembler.batchDone(runs.map(runIdOf))
        manifest <- writer.finish(SyncStats(rawBytes = assembler.rawBytes, queries = 1L, syncMs = 0L))
      } yield manifest.runs

      written shouldBe Right((unreadable.size + runs.size).toLong)
    }

    def fixtureReplayer(): RunReplayer = {
      val currentRecordingProvider: Provider[CurrentRecording] = mock(classOf[Provider[CurrentRecording]])
      doReturn(new CurrentRecording(new CallMatcher(settings))).when(currentRecordingProvider).get()
      val engineWiring = new EngineWiring
      val jsonDiffer = new JsonDiffer
      new RunReplayer(
        replayAdapter = adapter,
        replaySettings = settings,
        productionWiring = new ProductionWiring(
          replayAdapter = adapter,
          replaySettings = settings,
          engineWiring = engineWiring,
          currentRecordingProvider = currentRecordingProvider
        ),
        engineWiring = engineWiring,
        jsonDiffer = jsonDiffer,
        callComparer = new CallComparer(replayAdapter = adapter, replaySettings = settings, jsonDiffer = jsonDiffer),
        ruleEngine = new RuleEngine(replayAdapter = adapter, replaySettings = settings),
        verdictDecider = new VerdictDecider,
        differenceRenderer = new DifferenceRenderer(adapter)
      )(ExecutionContext.global)
    }

    // The results come one after the other, whatever the recorded run holds.
    def replayerSaying(results: Vector[RunResult]): RunReplayer = {
      val runReplayer = mock(classOf[RunReplayer])
      doReturn(Right(())).when(runReplayer).prepare()
      doReturn(results.head, results.tail: _*).when(runReplayer).replay(any())
      runReplayer
    }

    def replay(runReplayer: RunReplayer, wanted: Option[Set[String]]): Either[ReplayError, UnitSummary] =
      new HourReplay(
        replaySettings = settings,
        packReader = new PackReader,
        runReplayer = runReplayer,
        workerProgress = progress
      ).run(hour = hour, pack = pack, output = output, wanted = wanted)

    def results(): Vector[RunResult] =
      Using.resource(
        Source.fromInputStream(
          is = new GZIPInputStream(Files.newInputStream(output.resolve(DataLayout.ResultsFile))),
          enc = "UTF-8"
        )
      )(_.getLines().toVector.map(line => decode[RunResult](line).toTry.get))

    def summaryExists: Boolean = Files.exists(output.resolve(DataLayout.UnitFile))
  }

  "HourReplay" should {
    "give every run of a pack the verdict the generator planted" in {
      val fixture = new Fixture(examplesPerGroup = 1000)
      val planted = fixture.planted(300)
      def count(scenario: String): Long = planted.count(_.scenario == scenario).toLong
      fixture.writePack(unreadable = Vector.empty, runs = planted)

      val summary = fixture.replay(runReplayer = fixture.fixtureReplayer(), wanted = None)

      // The scenarios must really be in the pack, or the checks below would pass on nothing.
      planted.map(_.scenario).toSet shouldBe
        Set(FixtureSyntheticAgent.Plain, FixtureSyntheticAgent.Bulk, FixtureSyntheticAgent.LostOutput)
      fixture.results().map(result => (result.runId, result.verdict)) shouldBe
        planted.map(run => (runIdOf(run), run.expectedVerdict))
      summary.map { found =>
        (
          found.runs,
          found.verdicts,
          found.groups.map(group => (group.verdict, group.reasonKind, group.reason, group.runs)).toSet
        )
      } shouldBe Right(
        (
          planted.size.toLong,
          planted.groupMapReduce(_.expectedVerdict.name)(_ => 1L)(_ + _),
          Set(
            (Verdict.Mismatch, ReasonKind.Difference, "state /total changed", count(FixtureSyntheticAgent.Bulk)),
            (
              Verdict.CouldntReplay,
              ReasonKind.MissingData,
              "OUTPUT row missing",
              count(FixtureSyntheticAgent.LostOutput)
            )
          )
        )
      )
    }

    "count verdicts and rule hits, and group the runs that share a verdict and a reason" in {
      val fixture = new Fixture(examplesPerGroup = 1)
      fixture.writePack(unreadable = Vector.empty, runs = fixture.planted(said.size))

      val summary = fixture.replay(runReplayer = fixture.replayerSaying(said), wanted = None)

      // How long the hour took and how much heap it used differ from one replay to the next.
      summary.map(_.copy(replayMs = 0L, peakHeapMb = 0L)) shouldBe Right(
        UnitSummary(
          hour = "2026112810",
          done = true,
          failure = None,
          runs = 6L,
          verdicts = Map(
            Verdict.Match.name -> 1L,
            Verdict.Mismatch.name -> 2L,
            Verdict.ExpectedDifference.name -> 2L,
            Verdict.CouldntReplay.name -> 1L
          ),
          groups = Vector(
            GroupSummary(
              verdict = Verdict.Mismatch,
              reasonKind = ReasonKind.Difference,
              reason = "state /total changed",
              runs = 2L,
              examples = Vector(RunRef(hour = "2026112810", runId = "r-2")),
              differences = Vector(changedTotal(recorded = 540, replayed = 600, ruleId = None))
            ),
            GroupSummary(
              verdict = Verdict.ExpectedDifference,
              reasonKind = ReasonKind.ApprovedRules,
              reason = "rounding",
              runs = 2L,
              examples = Vector(RunRef(hour = "2026112810", runId = "r-4")),
              differences = Vector(changedTotal(recorded = 10, replayed = 11, ruleId = Some("rounding")))
            ),
            GroupSummary(
              verdict = Verdict.CouldntReplay,
              reasonKind = ReasonKind.MissingData,
              reason = "OUTPUT row missing",
              runs = 1L,
              examples = Vector(RunRef(hour = "2026112810", runId = "r-5")),
              differences = Vector.empty
            )
          ),
          ruleHits = Map("rounding" -> 2L),
          proposedRuleHits = Map("bulk-discount" -> 2L),
          replayMs = 0L,
          slowestRunMicros = 40L,
          peakHeapMb = 0L
        )
      )
    }

    "write one result line per run, and the summary of the hour next to it" in {
      val fixture = new Fixture(examplesPerGroup = 1000)
      fixture.writePack(unreadable = Vector.empty, runs = fixture.planted(said.size))

      val summary = fixture.replay(runReplayer = fixture.replayerSaying(said), wanted = None)

      fixture.results() shouldBe said
      summary.map(_.asJson.noSpaces) shouldBe Right(Files.readString(fixture.output.resolve(DataLayout.UnitFile)))
    }

    "replay only the wanted runs of the pack" in {
      val fixture = new Fixture(examplesPerGroup = 1000)
      val planted = fixture.planted(5)
      val wanted = Vector(runIdOf(planted(1)), runIdOf(planted(3)))
      val runReplayer = fixture.replayerSaying(said.take(1))
      fixture.writePack(unreadable = Vector.empty, runs = planted)

      fixture.replay(runReplayer = runReplayer, wanted = Some(wanted.toSet)).map(_.runs) shouldBe Right(2L)

      val replayed = ArgumentCaptor.forClass(classOf[RecordedRun])
      verify(runReplayer, times(2)).replay(replayed.capture())
      replayed.getAllValues.asScala.toVector.map(_.runId) shouldBe wanted
    }

    "report the runs of the pack, then every run it replayed, and step through its phases" in {
      val fixture = new Fixture(examplesPerGroup = 1000)
      fixture.writePack(unreadable = Vector.empty, runs = fixture.planted(said.size))

      fixture.replay(runReplayer = fixture.replayerSaying(said), wanted = None).map(_.runs) shouldBe Right(6L)

      val order = callOrder(fixture.progress)
      order.verify(fixture.progress).expectRuns(6L)
      order.verify(fixture.progress).enter("replaying")
      order.verify(fixture.progress, times(6)).runReplayed()
      order.verify(fixture.progress).enter("finishing")
    }

    "report only the wanted runs as the runs it will replay" in {
      val fixture = new Fixture(examplesPerGroup = 1000)
      val planted = fixture.planted(5)
      fixture.writePack(unreadable = Vector.empty, runs = planted)

      fixture.replay(
        runReplayer = fixture.replayerSaying(said.take(1)),
        wanted = Some(Set(runIdOf(planted(1)), runIdOf(planted(3))))
      ).map(_.runs) shouldBe Right(2L)

      verify(fixture.progress).expectRuns(2L)
      verify(fixture.progress, times(2)).runReplayed()
    }

    "say Couldn't replay for a record it cannot read, and go on with the next run" in {
      val fixture = new Fixture(examplesPerGroup = 1000)
      val runReplayer = fixture.replayerSaying(said.take(1))
      fixture.writePack(unreadable = Vector("r-broken"), runs = fixture.planted(1))

      fixture.replay(runReplayer = runReplayer, wanted = None).map(_.verdicts) shouldBe
        Right(Map(Verdict.CouldntReplay.name -> 1L, Verdict.Match.name -> 1L))
      verify(runReplayer, times(1)).replay(any())
      fixture.results() shouldBe Vector(
        result(
          runId = "r-broken",
          verdict = Verdict.CouldntReplay,
          reason = Reason(kind = ReasonKind.BadInput, detail = "unreadable recorded run")
        ).copy(outcome = None),
        said.head
      )
    }

    "replay nothing when the production wiring is refused" in {
      val fixture = new Fixture(examplesPerGroup = 1000)
      val runReplayer = mock(classOf[RunReplayer])
      doReturn(Left(ReplayError.Setup("boundary without a fake: replay.fixture.PriceClient")))
        .when(runReplayer)
        .prepare()
      fixture.writePack(unreadable = Vector.empty, runs = fixture.planted(1))

      fixture.replay(runReplayer = runReplayer, wanted = None) shouldBe
        Left(ReplayError.Setup("boundary without a fake: replay.fixture.PriceClient"))
      verify(runReplayer, never()).replay(any())
      Files.exists(fixture.output) shouldBe false
    }

    "fail without a summary when the hour has no pack" in {
      val fixture = new Fixture(examplesPerGroup = 1000)
      val manifest = fixture.pack.resolve(DataLayout.ManifestFile)

      fixture.replay(runReplayer = fixture.replayerSaying(said.take(1)), wanted = None) shouldBe Left(
        ReplayError.Io(s"bad pack 10: no readable manifest (java.nio.file.NoSuchFileException: $manifest)")
      )
      fixture.summaryExists shouldBe false
    }

    "report a run that makes the replayer itself fail, and go on with the hour" in {
      val fixture = new Fixture(examplesPerGroup = 1000)
      val runReplayer = mock(classOf[RunReplayer])
      doReturn(Right(())).when(runReplayer).prepare()
      doThrow(new IllegalStateException("made-up recorded data in a message")).when(runReplayer).replay(any())
      val planted = fixture.planted(2)
      fixture.writePack(unreadable = Vector.empty, runs = planted)

      val summary = fixture.replay(runReplayer = runReplayer, wanted = None)

      // Only the kind of the failure is kept: its message could hold recorded data.
      val reason = Reason(kind = ReasonKind.UnitFailed, detail = "the replay failed: IllegalStateException")
      fixture.results() shouldBe
        planted.map(run =>
          result(runId = runIdOf(run), verdict = Verdict.CouldntReplay, reason = reason).copy(outcome = None)
        )
      summary.map(found => (found.done, found.runs, found.verdicts)) shouldBe
        Right((true, 2L, Map(Verdict.CouldntReplay.name -> 2L)))
      verify(runReplayer, times(2)).replay(any())
      fixture.summaryExists shouldBe true
    }

    "fail when the folder for the results cannot be created" in {
      val fixture = new Fixture(examplesPerGroup = 1000)
      val inTheWay = fixture.output.getParent
      Files.createDirectories(inTheWay.getParent)
      Files.createFile(inTheWay)

      fixture.replay(runReplayer = fixture.replayerSaying(said.take(1)), wanted = None) match {
        case Left(error: ReplayError.Io) => error.message should startWith(s"cannot create ${fixture.output}: ")
        case other => fail(s"expected an I/O error, got $other")
      }
      fixture.summaryExists shouldBe false
    }
  }
}

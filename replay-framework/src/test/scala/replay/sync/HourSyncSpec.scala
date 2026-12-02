package replay.sync

import cats.data.EitherT
import io.circe.Json
import io.circe.jawn.parse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.LocalDate
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.{inOrder => callOrder}
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AsyncWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.fixture.FixtureAdapter
import replay.fixture.FixtureSyntheticAgent
import replay.mock.QuerySlots
import replay.mock.SourceModel
import replay.mock.SyntheticRun
import replay.mock.SyntheticRunSource
import replay.model.HourId
import replay.model.RecordedCall
import replay.model.RecordedRun
import replay.model.ReplayError
import replay.model.RowKind
import replay.model.WorkItemRecord
import replay.progress.WorkerProgress
import replay.source.FetchSummary
import replay.source.RunSource
import replay.store.BadRecord
import replay.store.DataLayout
import replay.store.GzipMembers
import replay.store.PackManifest
import replay.store.PackReader
import replay.store.PackWriter
import replay.store.SyncStats
import scala.collection.mutable
import scala.concurrent.Future
import scala.jdk.CollectionConverters._
import scala.util.Using

class HourSyncSpec extends AsyncWordSpec with Matchers {

  private val hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 10)
  private val session = "spec"
  private val manifest = PackManifest(
    schemaVersion = PackManifest.SchemaVersion,
    agent = "agent-a",
    hour = hour.key,
    runs = 500,
    rawBytes = 1234,
    packBytes = 300,
    queries = 3,
    syncMs = 15,
    createdAt = "2026-11-28T11:00:00Z"
  )

  private def fetched(result: Either[ReplayError, FetchSummary]): EitherT[Future, ReplayError, FetchSummary] =
    EitherT(Future.successful(result))

  // HourSync alone: the source, the assembler and the writer are mocks, and every step succeeds until a spec says not.
  private final class Fixture {
    val source: RunSource = mock(classOf[RunSource])
    val assembler: PackAssembler = mock(classOf[PackAssembler])
    val writer: PackWriter = mock(classOf[PackWriter])
    val progress: WorkerProgress = mock(classOf[WorkerProgress])
    val target: Path = Paths.get("made-up-store").resolve("10")
    doReturn(Right(())).when(writer).start(hour = hour, session = session, target = target)
    doReturn(fetched(Right(FetchSummary(runs = 500, queries = 3))))
      .when(source)
      .fetchRuns(hour = hour, batchSize = 250, sink = assembler)
    doReturn(fetched(Right(FetchSummary(runs = 2, queries = 1))))
      .when(source)
      .fetchRunsById(hour = hour, runIds = Vector("r-8", "r-9"), sink = assembler)
    doReturn(1234L).when(assembler).rawBytes
    doReturn(Right(manifest)).when(writer).finish(any())
    val sync = new HourSync(
      replaySettings = TestSettings.load(Map("batchSize" -> "250")),
      runSource = source,
      packAssembler = assembler,
      packWriter = writer,
      workerProgress = progress
    )

    def wholeHour(): Future[Either[ReplayError, PackManifest]] =
      sync.wholeHour(hour = hour, session = session, target = target).value
  }

  // HourSync with the real parts around it: the stand-in warehouse as the source, and a pack on disk.
  private final class Pipeline(adapter: ReplayAdapter) {
    val dataRoot: Path = Files.createTempDirectory("replay-hour-sync-spec")
    private val settings = TestSettings.load(
      Map("dataRoot" -> dataRoot.toString, "batchSize" -> "8", "mock.runsPerHour" -> "50", "mock.payloadKb" -> "1")
    )
    val layout = new DataLayout(replaySettings = settings, replayAdapter = adapter)
    private val writer = new PackWriter(dataLayout = layout, replayAdapter = adapter)
    // Not started, so it counts and writes no file.
    private val progress = new WorkerProgress(settings)
    private val assembler = new PackAssembler(
      replayAdapter = adapter,
      gzipMembers = new GzipMembers(settings),
      packWriter = writer,
      workerProgress = progress
    )
    private val source = new SyntheticRunSource(
      replaySettings = settings,
      replayAdapter = adapter,
      sourceModel = new SourceModel(settings),
      querySlots = new QuerySlots(settings)
    )
    val sync = new HourSync(
      replaySettings = settings,
      runSource = source,
      packAssembler = assembler,
      packWriter = writer,
      workerProgress = progress
    )

    // What the generator recorded for every run of the hour, in the order of the run ids.
    lazy val planted: Vector[(String, SyntheticRun)] = {
      val agent = new FixtureSyntheticAgent
      (0 until SyntheticRunSource.runsIn(hour = hour, replaySettings = settings)).toVector.map { index =>
        val runId = SyntheticRunSource.runId(hour = hour, index = index)
        runId -> agent.run(
          runId = runId,
          hour = hour,
          random = SyntheticRunSource.randomFor(hour = hour, index = index, replaySettings = settings),
          payloadKb = settings.mock.payloadKb
        )
      }
    }

    def read(pack: Path): Vector[Either[BadRecord, RecordedRun]] = {
      val handled = mutable.Buffer.empty[Either[BadRecord, RecordedRun]]
      new PackReader().read(pack = pack, wanted = _ => true)(handled += _)
      handled.toVector
    }

    def files: Vector[Path] =
      Using.resource(Files.walk(dataRoot))(_.iterator().asScala.toVector).filter(Files.isRegularFile(_))
  }

  private def json(text: String): Json =
    parse(text).getOrElse(fail(s"the generator made a payload that is not JSON: $text"))

  // The recorded run that the rows of a fixture run must become. The generator makes the INPUT rows and the calls
  // in the order of their time, so no sorting is needed here.
  private def recorded(runId: String, run: SyntheticRun): RecordedRun = {
    val (inputs, outputs) = run.taskRows.partition(_.kind == RowKind.Input)
    RecordedRun(
      runId = runId,
      hour = hour,
      tenantId = inputs.head.tenantId,
      subjectId = None,
      items = inputs.map { input =>
        WorkItemRecord(
          workItemId = input.workItemId,
          stateId = input.stateId,
          createdAt = input.createdAt,
          input = Some(json(input.payload)),
          output = outputs.find(_.workItemId == input.workItemId).map(output => json(output.payload))
        )
      },
      calls = run.callRows.map { call =>
        RecordedCall(
          dependency = call.dependency,
          method = call.method,
          createdAt = call.createdAt,
          request = json(call.request),
          response = call.response.map(json),
          error = call.error
        )
      }
    )
  }

  private def rawBytes(runs: Vector[SyntheticRun]): Long =
    runs
      .flatMap(run =>
        run.taskRows.map(_.payload) ++ run.callRows.flatMap(call => call.request +: call.response.toVector)
      )
      .map(_.getBytes(StandardCharsets.UTF_8).length.toLong)
      .sum

  "HourSync" should {
    "open the pack, fetch the hour in batches of the configured size, and finish with what was measured" in {
      val fixture = new Fixture
      fixture.wholeHour().map { synced =>
        val stats = ArgumentCaptor.forClass(classOf[SyncStats])
        val order = callOrder(fixture.assembler, fixture.writer, fixture.source)
        order.verify(fixture.assembler).start(hour)
        order.verify(fixture.writer).start(hour = hour, session = session, target = fixture.target)
        order.verify(fixture.source).fetchRuns(hour = hour, batchSize = 250, sink = fixture.assembler)
        order.verify(fixture.assembler).rawBytes
        order.verify(fixture.writer).finish(stats.capture())
        verify(fixture.writer, never()).abort()

        // The duration comes from the clock.
        stats.getValue.copy(syncMs = 0) shouldBe SyncStats(rawBytes = 1234, queries = 3, syncMs = 0)
        synced shouldBe Right(manifest)
      }
    }

    "say that it pulls before the fetch, and that it finishes after it" in {
      val fixture = new Fixture
      fixture.wholeHour().map { synced =>
        val order = callOrder(fixture.progress, fixture.writer, fixture.source)
        order.verify(fixture.writer).start(hour = hour, session = session, target = fixture.target)
        order.verify(fixture.progress).enter("pulling")
        order.verify(fixture.source).fetchRuns(hour = hour, batchSize = 250, sink = fixture.assembler)
        order.verify(fixture.progress).enter("finishing")
        order.verify(fixture.writer).finish(any())
        synced shouldBe Right(manifest)
      }
    }

    "fetch a few runs by id instead of the whole hour" in {
      val fixture = new Fixture
      val runIds = Vector("r-8", "r-9")
      fixture.sync.someRuns(hour = hour, session = session, target = fixture.target, runIds = runIds).value.map {
        synced =>
          val stats = ArgumentCaptor.forClass(classOf[SyncStats])
          verify(fixture.source).fetchRunsById(hour = hour, runIds = runIds, sink = fixture.assembler)
          verify(fixture.source, never()).fetchRuns(any(), anyInt(), any())
          verify(fixture.writer).finish(stats.capture())
          verify(fixture.writer, never()).abort()

          stats.getValue.copy(syncMs = 0) shouldBe SyncStats(rawBytes = 1234, queries = 1, syncMs = 0)
          synced shouldBe Right(manifest)
      }
    }

    "not query the source when the pack cannot be opened" in {
      val fixture = new Fixture
      val refused = ReplayError.Io("cannot open the pack: java.io.IOException: No space left on device")
      doReturn(Left(refused)).when(fixture.writer).start(hour = hour, session = session, target = fixture.target)

      fixture.wholeHour().map { synced =>
        verify(fixture.source, never()).fetchRuns(any(), anyInt(), any())
        verify(fixture.writer, never()).finish(any())
        verify(fixture.writer).abort()
        synced shouldBe Left(refused)
      }
    }

    "remove the half-built pack when the fetch gives an error" in {
      val fixture = new Fixture
      val failed = ReplayError.Io("a warehouse query failed: timeout")
      doReturn(fetched(Left(failed)))
        .when(fixture.source)
        .fetchRuns(hour = hour, batchSize = 250, sink = fixture.assembler)

      fixture.wholeHour().map { synced =>
        verify(fixture.writer, never()).finish(any())
        verify(fixture.writer).abort()
        verify(fixture.progress, never()).enter("finishing")
        synced shouldBe Left(failed)
      }
    }

    "turn a crash of the fetch into an error that names the hour, and remove the half-built pack" in {
      val fixture = new Fixture
      val crashed =
        EitherT[Future, ReplayError, FetchSummary](Future.failed(new IllegalStateException("connection lost")))
      doReturn(crashed).when(fixture.source).fetchRuns(hour = hour, batchSize = 250, sink = fixture.assembler)

      fixture.wholeHour().map { synced =>
        verify(fixture.writer, never()).finish(any())
        verify(fixture.writer).abort()
        synced shouldBe Left(
          ReplayError.Fatal("sync of hour 2026112810 failed: java.lang.IllegalStateException: connection lost")
        )
      }
    }

    "remove the half-built pack when it cannot be finished" in {
      val fixture = new Fixture
      val failed = ReplayError.Io("cannot finish the pack: java.io.IOException: No space left on device")
      doReturn(Left(failed)).when(fixture.writer).finish(any())

      fixture.wholeHour().map { synced =>
        verify(fixture.writer).abort()
        synced shouldBe Left(failed)
      }
    }

    "pull a made-up hour of the fixture agent into a pack that reads back run for run" in {
      val pipeline = new Pipeline(new FixtureAdapter)
      val pack = pipeline.layout.packDirectory(hour)
      pipeline.sync.wholeHour(hour = hour, session = session, target = pack).value.map { synced =>
        // The duration and the time of writing come from the clock.
        synced.map(_.copy(syncMs = 0, createdAt = "")) shouldBe Right(
          PackManifest(
            schemaVersion = 1,
            agent = "fixture",
            hour = "2026112810",
            runs = pipeline.planted.size.toLong,
            rawBytes = rawBytes(pipeline.planted.map { case (_, run) => run }),
            packBytes = Files.size(pack.resolve(DataLayout.RunsFile)),
            queries = (pipeline.planted.size + 7) / 8L,
            syncMs = 0,
            createdAt = ""
          )
        )
        pipeline.read(pack) shouldBe pipeline.planted.map { case (runId, run) =>
          Right(recorded(runId = runId, run = run))
        }
        Files.exists(pipeline.layout.stagingDirectory(session = session, hour = hour)) shouldBe false
      }
    }

    "pull a few made-up runs by id into a pack of their own" in {
      val pipeline = new Pipeline(new FixtureAdapter)
      val pack = pipeline.layout.adhocPackDirectory(session = session, hour = hour)
      val wanted = Vector(pipeline.planted(5), pipeline.planted(2))
      val runIds = wanted.map { case (runId, _) => runId }
      pipeline.sync.someRuns(hour = hour, session = session, target = pack, runIds = runIds).value.map { synced =>
        synced.map(_.copy(syncMs = 0, createdAt = "")) shouldBe Right(
          PackManifest(
            schemaVersion = 1,
            agent = "fixture",
            hour = "2026112810",
            runs = 2,
            rawBytes = rawBytes(wanted.map { case (_, run) => run }),
            packBytes = Files.size(pack.resolve(DataLayout.RunsFile)),
            queries = 1,
            syncMs = 0,
            createdAt = ""
          )
        )
        pipeline.read(pack) shouldBe wanted.map { case (runId, run) => Right(recorded(runId = runId, run = run)) }
      }
    }

    "leave no file behind when the hour cannot be fetched" in {
      val adapter = mock(classOf[ReplayAdapter])
      doReturn("nobody").when(adapter).name
      val pipeline = new Pipeline(adapter)
      val pack = pipeline.layout.packDirectory(hour)
      pipeline.sync.wholeHour(hour = hour, session = session, target = pack).value.map { synced =>
        synced shouldBe Left(
          ReplayError.Setup("no synthetic agent named 'nobody' is registered for the stand-in warehouse")
        )
        pipeline.files shouldBe Vector.empty
      }
    }
  }
}

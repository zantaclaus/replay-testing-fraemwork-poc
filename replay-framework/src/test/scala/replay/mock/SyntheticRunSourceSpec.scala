package replay.mock

import java.nio.file.Files
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.{atLeast => atLeastTimes}
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.{inOrder => callOrder}
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.spy
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.stubbing.Answer
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AsyncWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.config.ReplaySettings
import replay.fixture.FixtureSyntheticAgent
import replay.model.CallRow
import replay.model.HourId
import replay.model.ReplayError
import replay.model.TaskRow
import replay.source.FetchSummary
import replay.source.RowSink
import scala.jdk.CollectionConverters._

class SyntheticRunSourceSpec extends AsyncWordSpec with Matchers {

  private val hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 10)

  // A small stand-in warehouse: about 20 runs in the hour of the specs, and no modelled waiting.
  private def settingsWith(overrides: Map[String, String] = Map.empty): ReplaySettings =
    TestSettings.load(
      Map(
        "dataRoot" -> Files.createTempDirectory("replay-synthetic-source-spec").toString,
        "mock.runsPerHour" -> "50",
        "mock.payloadKb" -> "1"
      ) ++ overrides
    )

  private def at(hourOfDay: Int): HourId = hour.copy(hour = hourOfDay)

  private final class Fixture(settings: ReplaySettings = settingsWith(), agentName: String = "fixture") {
    private val adapter = mock(classOf[ReplayAdapter])
    doReturn(agentName).when(adapter).name
    val sink: RowSink = mock(classOf[RowSink])
    doReturn(Right(())).when(sink).batchDone(any())
    val model: SourceModel = spy(new SourceModel(settings))
    val slots: QuerySlots = spy(new QuerySlots(settings))
    val source = new SyntheticRunSource(
      replaySettings = settings,
      replayAdapter = adapter,
      sourceModel = model,
      querySlots = slots
    )

    val runIds: Vector[String] = (0 until SyntheticRunSource.runsIn(hour = hour, replaySettings = settings)).toVector
      .map(index => SyntheticRunSource.runId(hour = hour, index = index))

    // What the fixture agent makes up for the run at this position in the hour.
    def planted(index: Int): SyntheticRun =
      new FixtureSyntheticAgent().run(
        runId = runIds(index),
        hour = hour,
        random = SyntheticRunSource.randomFor(hour = hour, index = index, replaySettings = settings),
        payloadKb = settings.mock.payloadKb
      )

    def taskRows: Vector[TaskRow] = {
      val rows = ArgumentCaptor.forClass(classOf[TaskRow])
      verify(sink, atLeastTimes(0)).taskRow(rows.capture())
      rows.getAllValues.asScala.toVector
    }

    def callRows: Vector[CallRow] = {
      val rows = ArgumentCaptor.forClass(classOf[CallRow])
      verify(sink, atLeastTimes(0)).callRow(rows.capture())
      rows.getAllValues.asScala.toVector
    }

    def batches: Vector[Vector[String]] = {
      val done = ArgumentCaptor.forClass(classOf[Vector[String]])
      verify(sink, atLeastTimes(0)).batchDone(done.capture())
      done.getAllValues.asScala.toVector
    }

    // From here on the sink notes when the first row of every run reaches it.
    def arrivals(): ConcurrentHashMap[String, Long] = {
      val arrivedAt = new ConcurrentHashMap[String, Long]()
      val taskRowArrives: Answer[AnyRef] = invocation => {
        arrivedAt.putIfAbsent(invocation.getArgument[TaskRow](0).runId, System.currentTimeMillis())
        null
      }
      val callRowArrives: Answer[AnyRef] = invocation => {
        arrivedAt.putIfAbsent(invocation.getArgument[CallRow](0).runId, System.currentTimeMillis())
        null
      }
      doAnswer(taskRowArrives).when(sink).taskRow(any())
      doAnswer(callRowArrives).when(sink).callRow(any())
      arrivedAt
    }
  }

  "SyntheticRunSource" should {
    "name a run after its hour and its position in the hour" in {
      SyntheticRunSource.runId(hour = hour, index = 7) shouldBe "r-2026112810-000007"
    }

    "make late evening the busiest time of the day and late morning the quietest" in {
      val settings = settingsWith(Map("mock.runsPerHour" -> "1000"))

      // The day curve gives 1.6 times the average at 22:00 and 0.4 times at 10:00, each within 5 percent.
      SyntheticRunSource.runsIn(hour = at(22), replaySettings = settings) shouldBe 1600 +- 80
      SyntheticRunSource.runsIn(hour = at(10), replaySettings = settings) shouldBe 400 +- 20
    }

    "give every hour at least one run" in {
      SyntheticRunSource.runsIn(hour = hour, replaySettings = settingsWith(Map("mock.runsPerHour" -> "0"))) shouldBe 1
    }

    "give an hour the same number of runs for the same seed, and not the same number for every seed" in {
      def runsFor(seed: Int): Int =
        SyntheticRunSource.runsIn(
          hour = at(22),
          replaySettings = settingsWith(Map("mock.runsPerHour" -> "1000", "mock.seed" -> seed.toString))
        )

      runsFor(1) shouldBe runsFor(1)
      (1 to 5).map(runsFor).distinct.size should be > 1
    }

    "give a run the same random numbers for the same seed, hour and position, and other numbers otherwise" in {
      val settings = settingsWith()
      def firstDraw(inHour: HourId, index: Int, replaySettings: ReplaySettings): Long =
        SyntheticRunSource.randomFor(hour = inHour, index = index, replaySettings = replaySettings).nextLong()
      val draw = firstDraw(inHour = hour, index = 3, replaySettings = settings)

      firstDraw(inHour = hour, index = 3, replaySettings = settings) shouldBe draw
      Vector(
        firstDraw(inHour = hour, index = 4, replaySettings = settings),
        firstDraw(inHour = hour.next, index = 3, replaySettings = settings),
        firstDraw(inHour = hour, index = 3, replaySettings = settingsWith(Map("mock.seed" -> "43")))
      ) should contain noElementsOf Vector(draw)
    }

    "give no run of one hour the random numbers of a run of the next hour" in {
      val settings = settingsWith()
      def firstDraws(inHour: HourId): Set[Long] = (0 until 300).map { index =>
        SyntheticRunSource.randomFor(hour = inHour, index = index, replaySettings = settings).nextLong()
      }.toSet

      // Made-up runs must not repeat from hour to hour: a mistake that shows in one hour would then show in all.
      firstDraws(hour).intersect(firstDraws(hour.next)) shouldBe Set.empty
    }

    "count the runs of an hour" in {
      val fixture = new Fixture
      fixture.source.countRuns(hour).value.map(_ shouldBe Right(fixture.runIds.size.toLong))
    }

    "deliver exactly the runs it counted, batch by batch and one query per batch" in {
      val fixture = new Fixture
      for {
        counted <- fixture.source.countRuns(hour).value
        fetched <- fixture.source.fetchRuns(hour = hour, batchSize = 8, sink = fixture.sink).value
      } yield {
        val batches = fixture.batches

        batches shouldBe fixture.runIds.grouped(8).toVector
        fetched shouldBe Right(FetchSummary(runs = fixture.runIds.size.toLong, queries = batches.size.toLong))
        counted shouldBe fetched.map(_.runs)
      }
    }

    "deliver the rows that the agent made up for each run, unordered like the real warehouse does" in {
      val fixture = new Fixture
      fixture.source.fetchRuns(hour = hour, batchSize = 8, sink = fixture.sink).value.map { _ =>
        val planted = fixture.runIds.indices.toVector.map(fixture.planted)

        fixture.taskRows shouldBe planted.flatMap(_.taskRows.reverse)
        fixture.callRows shouldBe planted.flatMap(_.callRows.reverse)
      }
    }

    "deliver all rows of a batch, calls first, before it says that the batch is done" in {
      val fixture = new Fixture
      val planted = fixture.planted(0)
      fixture.source.fetchRunsById(hour = hour, runIds = Vector(fixture.runIds(0)), sink = fixture.sink).value.map {
        _ =>
          val order = callOrder(fixture.sink)
          order.verify(fixture.sink, times(planted.callRows.size)).callRow(any())
          order.verify(fixture.sink, times(planted.taskRows.size)).taskRow(any())
          order.verify(fixture.sink).batchDone(Vector(fixture.runIds(0)))
          succeed
      }
    }

    "give the same runs for the same seed, and other runs for another seed" in {
      val first = new Fixture
      val second = new Fixture
      val other = new Fixture(settings = settingsWith(Map("mock.seed" -> "43")))
      for {
        _ <- first.source.fetchRuns(hour = hour, batchSize = 8, sink = first.sink).value
        _ <- second.source.fetchRuns(hour = hour, batchSize = 8, sink = second.sink).value
        _ <- other.source.fetchRuns(hour = hour, batchSize = 8, sink = other.sink).value
      } yield {
        second.taskRows shouldBe first.taskRows
        second.callRows shouldBe first.callRows
        other.taskRows should not be first.taskRows
      }
    }

    "fetch named runs in one query, with the rows they have in the whole hour" in {
      val fixture = new Fixture
      val runIds = Vector(fixture.runIds(5), fixture.runIds(2))
      fixture.source.fetchRunsById(hour = hour, runIds = runIds, sink = fixture.sink).value.map { fetched =>
        val planted = Vector(fixture.planted(5), fixture.planted(2))

        fixture.taskRows shouldBe planted.flatMap(_.taskRows.reverse)
        fixture.callRows shouldBe planted.flatMap(_.callRows.reverse)
        fixture.batches shouldBe Vector(runIds)
        fetched shouldBe Right(FetchSummary(runs = 2, queries = 1))
      }
    }

    "deliver no rows for a run id that is not one of its own" in {
      val fixture = new Fixture
      fixture.source.fetchRunsById(hour = hour, runIds = Vector("not-a-run"), sink = fixture.sink).value.map {
        fetched =>
          verify(fixture.sink, never()).taskRow(any())
          verify(fixture.sink, never()).callRow(any())
          fixture.batches shouldBe Vector(Vector("not-a-run"))
          fetched shouldBe Right(FetchSummary(runs = 1, queries = 1))
      }
    }

    "deliver no rows for a run id of another hour, or one beyond the runs of the hour" in {
      val fixture = new Fixture
      val strangers = Vector(
        SyntheticRunSource.runId(hour = hour.next, index = 0),
        SyntheticRunSource.runId(hour = hour, index = fixture.runIds.size)
      )
      // A real warehouse has no rows for them. The stand-in must not make some up.
      fixture.source.fetchRunsById(hour = hour, runIds = strangers, sink = fixture.sink).value.map { fetched =>
        verify(fixture.sink, never()).taskRow(any())
        verify(fixture.sink, never()).callRow(any())
        fetched shouldBe Right(FetchSummary(runs = 2, queries = 1))
      }
    }

    "run no query when no run is named" in {
      val fixture = new Fixture
      fixture.source.fetchRunsById(hour = hour, runIds = Vector.empty, sink = fixture.sink).value.map { fetched =>
        verify(fixture.slots, never()).acquire()
        fixture.batches shouldBe Vector.empty
        fetched shouldBe Right(FetchSummary(runs = 0, queries = 0))
      }
    }

    "refuse to fetch for an adapter that has no synthetic agent" in {
      val fixture = new Fixture(agentName = "nobody")
      fixture.source.fetchRuns(hour = hour, batchSize = 8, sink = fixture.sink).value.map { fetched =>
        verify(fixture.slots, never()).acquire()
        fixture.batches shouldBe Vector.empty
        fetched shouldBe Left(
          ReplayError.Setup("no synthetic agent named 'nobody' is registered for the stand-in warehouse")
        )
      }
    }

    "stop at the first batch that the sink cannot take" in {
      val fixture = new Fixture
      val refused = ReplayError.Io("cannot write the pack: java.io.IOException: No space left on device")
      doReturn(Left(refused)).when(fixture.sink).batchDone(any())

      fixture.source.fetchRuns(hour = hour, batchSize = 8, sink = fixture.sink).value.map { fetched =>
        fixture.batches shouldBe Vector(fixture.runIds.take(8))
        fetched shouldBe Left(refused)
      }
    }

    "hold one query slot per query and give every slot back" in {
      val fixture = new Fixture
      fixture.source.fetchRuns(hour = hour, batchSize = 8, sink = fixture.sink).value.map { fetched =>
        val queries = fixture.runIds.grouped(8).size
        verify(fixture.slots, times(queries)).acquire()
        verify(fixture.slots, times(queries)).release(any())

        fixture.slots.active shouldBe 0
        fetched shouldBe Right(FetchSummary(runs = fixture.runIds.size.toLong, queries = queries.toLong))
      }
    }

    "refuse a query when the warehouse is at its cap of concurrent queries" in {
      val fixture = new Fixture(settings = settingsWith(Map("mock.sourceModel.maxConcurrentQueries" -> "1")))
      val refused = ReplayError.Io("stand-in warehouse refused the query: 2 concurrent queries, the cap is 1")
      // Another query is running and holds the only slot.
      fixture.slots.acquire()

      for {
        counted <- fixture.source.countRuns(hour).value
        fetched <- fixture.source.fetchRuns(hour = hour, batchSize = 8, sink = fixture.sink).value
      } yield {
        verify(fixture.sink, never()).taskRow(any())
        verify(fixture.sink, never()).callRow(any())
        fixture.batches shouldBe Vector.empty
        Vector(counted, fetched) shouldBe Vector(Left(refused), Left(refused))
      }
    }

    "turn a crash while it delivers rows into an error, and give the slot back" in {
      val fixture = new Fixture
      doThrow(new IllegalStateException("the sink is closed")).when(fixture.sink).callRow(any())

      fixture.source.fetchRuns(hour = hour, batchSize = 8, sink = fixture.sink).value.map { fetched =>
        fixture.batches shouldBe Vector.empty
        fixture.slots.active shouldBe 0
        fetched shouldBe Left(
          ReplayError.Io("stand-in warehouse failed: java.lang.IllegalStateException: the sink is closed")
        )
      }
    }

    "send nothing during the fixed cost of a query, and then run after run until the query ends" in {
      // A quick model in real time: 300 ms before the first run, and 40 ms for every run.
      val fixture = new Fixture(settings =
        settingsWith(
          Map(
            "mock.sourceModel.timeScale" -> "1",
            "mock.sourceModel.fixedMs" -> "300",
            "mock.sourceModel.perRunMs" -> "40"
          )
        )
      )
      val runIds = fixture.runIds.take(4)
      val arrivedAt = fixture.arrivals()
      val started = System.currentTimeMillis()

      fixture.source.fetchRunsById(hour = hour, runIds = runIds, sink = fixture.sink).value.map { fetched =>
        val ended = System.currentTimeMillis()
        val waited = runIds.map(runId => arrivedAt.get(runId) - started)

        // A run never arrives before its time. How much later it arrives depends on the machine.
        waited.zip(Vector(300L, 340L, 380L, 420L)).map { case (seen, due) => seen >= due } shouldBe
          Vector(true, true, true, true)
        (ended - started) should be >= 460L
        (0 to 3).foreach(position => verify(fixture.model).arrivalMs(position = position, activeStreams = 1))
        fetched shouldBe Right(FetchSummary(runs = 4, queries = 1))
      }
    }

    "hold the chosen hour before the chosen run of the hour, in whichever batch that run is" in {
      val fixture = new Fixture(settings =
        settingsWith(
          Map(
            "mock.sourceModel.stallHour" -> hour.key,
            "mock.sourceModel.stallAfterRuns" -> "3",
            "mock.sourceModel.stallSeconds" -> "1"
          )
        )
      )
      val arrivedAt = fixture.arrivals()

      fixture.source.fetchRuns(hour = hour, batchSize = 2, sink = fixture.sink).value.map { fetched =>
        // The fourth run of the hour is the second run of the second batch.
        (arrivedAt.get(fixture.runIds(3)) - arrivedAt.get(fixture.runIds(2))) should be >= 1000L
        verify(fixture.model).stallMs(hour = hour, index = 3L)
        fetched.map(_.runs) shouldBe Right(fixture.runIds.size.toLong)
      }
    }

    "ask the source model how long a query takes, from its size and the number of running queries" in {
      val settings = settingsWith()
      val fixture = new Fixture(settings = settings)
      val runs = fixture.runIds.size
      val modelled = new SourceModel(settings).fetchMs(runs = runs, activeStreams = 1)

      for {
        _ <- fixture.source.countRuns(hour).value
        _ <- fixture.source.fetchRuns(hour = hour, batchSize = runs, sink = fixture.sink).value
      } yield {
        verify(fixture.model).countMs(1)
        verify(fixture.model).fetchMs(runs = runs, activeStreams = 1)
        verify(fixture.model).sleepMs(500.0)
        verify(fixture.model).sleepMs(modelled)
        succeed
      }
    }
  }
}

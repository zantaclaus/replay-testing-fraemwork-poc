package replay.progress

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.model.HourId
import replay.model.UnitProgress

class ProgressViewSpec extends AnyWordSpec with Matchers {

  // The defaults: a read every 30 s, a worker that writes every 2 s, stalled after 120 s, slow under half.
  private val progressView = new ProgressView(TestSettings.load())

  private val Start = 1796232000000L
  private val first = HourId.parse("2026112712").toOption.get
  private val second = first.next
  private val third = second.next
  private val fourth = third.next

  // A moment of the session, in seconds after its start.
  private def at(seconds: Long): Long = Start + seconds * 1000

  // What the sync worker of an hour wrote at a moment.
  private def pulling(hour: HourId, writtenAt: Long, runsDone: Long, bytesDone: Long, bytes: Long): UnitProgress =
    UnitProgress(
      step = "sync",
      hour = hour.key,
      pid = 4711L,
      at = writtenAt,
      phase = UnitProgress.Pulling,
      runsTotal = 0L,
      runsDone = runsDone,
      bytesDone = bytesDone,
      rows = bytes / 50000,
      bytes = bytes
    )

  private def replaying(hour: HourId, writtenAt: Long, runsTotal: Long, runsDone: Long): UnitProgress =
    UnitProgress(
      step = "replay",
      hour = hour.key,
      pid = 4712L,
      at = writtenAt,
      phase = UnitProgress.Replaying,
      runsTotal = runsTotal,
      runsDone = runsDone,
      bytesDone = 0L,
      rows = 0L,
      bytes = 0L
    )

  // A pull of 8 hours with 155,622 runs, read at a moment, with nothing done and nothing in flight yet.
  private def pull(atMs: Long): StageReading =
    StageReading(
      stage = Stage.Pull,
      atMs = atMs,
      hoursTotal = 8,
      hoursFailed = 0,
      runsTotal = 155622L,
      runsWaiting = 0L,
      done = Vector.empty,
      inFlight = Vector.empty
    )

  // One hour of 10,000 runs that is pulled since the start, read at a moment with the file it had then.
  private def oneHour(seconds: Long, progress: Option[UnitProgress]): StageReading =
    pull(at(seconds)).copy(inFlight =
      Vector(HourReading(hour = first, startedAtMs = at(0), expectedRuns = 10000L, progress = progress))
    )

  // The file of that hour, written one second before a read, with this many runs of 1 MB each in the pack.
  private def written(seconds: Long, runsDone: Long): Option[UnitProgress] =
    Some(
      pulling(
        hour = first,
        writtenAt = at(seconds - 1),
        runsDone = runsDone,
        bytesDone = runsDone * 1000000,
        bytes = runsDone * 1000000
      )
    )

  // The views of readings that come one after the other.
  private def views(progressView: ProgressView, readings: Vector[StageReading]): Vector[StageView] =
    readings.foldLeft(StageHistory.empty -> Vector.empty[StageView]) { case ((history, seen), reading) =>
      val (next, view) = progressView.next(history = history, reading = reading)
      next -> (seen :+ view)
    }._2

  private def states(seen: Vector[StageView]): Vector[HourState] = seen.flatMap(_.inFlight.map(_.state))

  "ProgressView" should {
    "add up what is done and what is in flight, and show every hour in flight with its share" in {
      val reading = pull(at(300)).copy(
        hoursFailed = 1,
        runsWaiting = 50000L,
        done = Vector(HourDone(hour = first, runs = 10000L, bytes = 2000000000L, workMs = 200000L)),
        inFlight = Vector(
          HourReading(
            hour = fourth,
            startedAtMs = at(250),
            expectedRuns = 20000L,
            progress = Some(
              pulling(
                hour = fourth,
                writtenAt = at(299),
                runsDone = 20000L,
                bytesDone = 4000000000L,
                bytes = 4000000000L
              ).copy(phase = UnitProgress.Finishing)
            )
          ),
          HourReading(hour = third, startedAtMs = at(200), expectedRuns = 16000L, progress = None),
          HourReading(
            hour = second,
            startedAtMs = at(100),
            expectedRuns = 12231L,
            progress = Some(
              pulling(
                hour = second,
                writtenAt = at(299),
                runsDone = 12000L,
                bytesDone = 2400000000L,
                bytes = 2500000000L
              )
            )
          )
        )
      )

      // 8.5 GB in the 200 s since the first worker began. A run is 200 KB on average, so that is 212.5 runs/s.
      // 66,231 runs are left: the hours that wait, 231 of the second hour and all of the third.
      progressView.next(history = StageHistory.empty, reading = reading)._2 shouldBe StageView(
        stage = Stage.Pull,
        hoursDone = 1,
        hoursTotal = 8,
        hoursFailed = 1,
        runsDone = 42000L,
        runsTotal = 155622L,
        bytes = 8500000000L,
        bytesPerSecond = 42500000.0,
        runsPerSecond = Some(212.5),
        secondsLeft = Some(312L),
        stalledHours = 0,
        inFlight = Vector(
          // Shares are rounded down, an hour that has not reported is starting, and no hour shows 100%.
          HourView(hour = second, phase = "pulling", percent = 98, state = HourState.Normal),
          HourView(hour = third, phase = "starting", percent = 0, state = HourState.Normal),
          HourView(hour = fourth, phase = "finishing", percent = 99, state = HourState.Normal)
        ),
        events = Vector.empty
      )
    }

    "show nothing but the plan before the first worker of the stage starts" in {
      progressView.next(history = StageHistory.empty, reading = pull(at(5))) shouldBe (
        StageHistory.empty -> StageView(
          stage = Stage.Pull,
          hoursDone = 0,
          hoursTotal = 8,
          hoursFailed = 0,
          runsDone = 0L,
          runsTotal = 155622L,
          bytes = 0L,
          bytesPerSecond = 0.0,
          runsPerSecond = None,
          secondsLeft = None,
          stalledHours = 0,
          inFlight = Vector.empty,
          events = Vector.empty
        )
      )
    }

    "measure MB per second from the bytes since the read before" in {
      def received(seconds: Long, bytes: Long): StageReading =
        oneHour(
          seconds = seconds,
          progress =
            Some(pulling(hour = first, writtenAt = at(seconds - 1), runsDone = 0L, bytesDone = 0L, bytes = bytes))
        )

      views(
        progressView = progressView,
        readings = Vector(
          received(seconds = 5, bytes = 0L),
          received(seconds = 35, bytes = 1500000000L),
          received(seconds = 65, bytes = 1500000000L)
        )
      ).map(_.bytesPerSecond) shouldBe Vector(0.0, 50000000.0, 0.0)
    }

    "give the speed in runs and the time left only after 30 seconds and the first batch, from the last 2 minutes" in {
      def received(seconds: Long, runsDone: Long, bytes: Long): StageReading =
        oneHour(
          seconds = seconds,
          progress = Some(
            pulling(
              hour = first,
              writtenAt = at(seconds - 1),
              runsDone = runsDone,
              bytesDone = runsDone * 1000000,
              bytes = bytes
            )
          )
        ).copy(runsWaiting = 30000L)

      // A run is 1 MB. After 65 s: 1.3 GB since the start is 20 runs/s, and 39,000 runs are left.
      // After 185 s: 3.6 GB in the last 120 s is 30 runs/s, and 36,000 runs are left.
      views(
        progressView = progressView,
        readings = Vector(
          received(seconds = 5, runsDone = 0L, bytes = 0L),
          received(seconds = 35, runsDone = 0L, bytes = 700000000L),
          received(seconds = 65, runsDone = 1000L, bytes = 1300000000L),
          received(seconds = 185, runsDone = 4000L, bytes = 4900000000L)
        )
      ).map(view => view.runsPerSecond -> view.secondsLeft) shouldBe Vector(
        None -> None,
        None -> None,
        Some(20.0) -> Some(1950L),
        Some(30.0) -> Some(1200L)
      )
    }

    "call an hour quiet while its worker writes and counts nothing new, and stalled after the limit, once" in {
      val seen = views(
        progressView = progressView,
        readings = Vector(
          oneHour(seconds = 5, progress = written(seconds = 5, runsDone = 0L)),
          oneHour(seconds = 35, progress = written(seconds = 35, runsDone = 2000L)),
          oneHour(seconds = 65, progress = written(seconds = 65, runsDone = 2000L)),
          oneHour(seconds = 95, progress = written(seconds = 95, runsDone = 2000L)),
          oneHour(seconds = 125, progress = written(seconds = 125, runsDone = 2000L)),
          oneHour(seconds = 155, progress = written(seconds = 155, runsDone = 2000L)),
          oneHour(seconds = 185, progress = written(seconds = 185, runsDone = 2000L)),
          oneHour(seconds = 215, progress = written(seconds = 215, runsDone = 4000L))
        )
      )

      states(seen) shouldBe Vector(
        HourState.Normal,
        HourState.Normal,
        HourState.Quiet(30000L),
        HourState.Quiet(60000L),
        HourState.Quiet(90000L),
        HourState.Stalled(120000L),
        HourState.Stalled(150000L),
        HourState.Normal
      )
      // One event when the hour stalls, none while it stays stalled, and one when it moves again.
      seen.map(_.events) shouldBe Vector(
        Vector.empty,
        Vector.empty,
        Vector.empty,
        Vector.empty,
        Vector.empty,
        Vector(
          HourStalled(
            stage = Stage.Pull,
            hour = first,
            silentMs = 120000L,
            runsDone = 2000L,
            runsTotal = 10000L,
            answers = true
          )
        ),
        Vector.empty,
        Vector(HourMovesAgain(stage = Stage.Pull, hour = first, silentMs = 150000L))
      )
      seen.map(_.stalledHours) shouldBe Vector(0, 0, 0, 0, 0, 1, 1, 0)
    }

    "say that the worker does not answer when the file itself is old" in {
      val last = written(seconds = 35, runsDone = 2000L)
      val seen = views(
        progressView = progressView,
        readings = Vector(
          oneHour(seconds = 5, progress = written(seconds = 5, runsDone = 0L)),
          oneHour(seconds = 35, progress = last),
          oneHour(seconds = 65, progress = last),
          oneHour(seconds = 95, progress = last),
          oneHour(seconds = 125, progress = last),
          oneHour(seconds = 155, progress = last)
        )
      )

      seen.last.events shouldBe Vector(
        HourStalled(
          stage = Stage.Pull,
          hour = first,
          silentMs = 120000L,
          runsDone = 2000L,
          runsTotal = 10000L,
          answers = false
        )
      )
    }

    "call an hour stalled whose worker never reports" in {
      val seen = views(
        progressView = progressView,
        readings = Vector(5L, 35L, 65L, 95L, 125L).map(seconds => oneHour(seconds = seconds, progress = None))
      )

      seen.map(_.inFlight) shouldBe Vector(
        HourState.Normal,
        HourState.Quiet(30000L),
        HourState.Quiet(60000L),
        HourState.Quiet(90000L),
        HourState.Stalled(120000L)
      ).map(state => Vector(HourView(hour = first, phase = "starting", percent = 0, state = state)))
      seen.last.events shouldBe Vector(
        HourStalled(
          stage = Stage.Pull,
          hour = first,
          silentMs = 120000L,
          runsDone = 0L,
          runsTotal = 10000L,
          answers = false
        )
      )
    }

    "count a read that comes much too late as one interval, so that a laptop that slept marks no hour stalled" in {
      val seen = views(
        progressView = progressView,
        readings = Vector(
          oneHour(seconds = 5, progress = written(seconds = 5, runsDone = 0L)),
          oneHour(seconds = 35, progress = written(seconds = 35, runsDone = 2000L)),
          oneHour(seconds = 65, progress = written(seconds = 65, runsDone = 2000L)),
          oneHour(seconds = 3665, progress = written(seconds = 3665, runsDone = 2000L))
        )
      )

      states(seen) shouldBe
        Vector(HourState.Normal, HourState.Normal, HourState.Quiet(30000L), HourState.Quiet(60000L))
      seen.flatMap(_.events) shouldBe Vector.empty
    }

    "learn nothing from a read that finds the same fresh file again" in {
      // A read every second, and a worker that writes every 2 seconds: every other read finds the file of before.
      val everySecond = new ProgressView(TestSettings.load(Map("progressSeconds" -> "1")))
      def read(atMs: Long, writtenAt: Long): StageReading =
        pull(Start + atMs).copy(inFlight =
          Vector(
            HourReading(
              hour = first,
              startedAtMs = Start,
              expectedRuns = 10000L,
              progress = Some(
                pulling(hour = first, writtenAt = Start + writtenAt, runsDone = 0L, bytesDone = 0L, bytes = 0L)
              )
            )
          )
        )

      states(
        views(
          progressView = everySecond,
          readings = Vector(
            read(atMs = 1000, writtenAt = 900),
            read(atMs = 2000, writtenAt = 900),
            read(atMs = 3000, writtenAt = 2900),
            read(atMs = 4000, writtenAt = 2900)
          )
        )
      ) shouldBe Vector(HourState.Normal, HourState.Normal, HourState.Quiet(1000L), HourState.Quiet(1000L))
    }

    "leave a stalled hour out of the time left" in {
      val stalledFile =
        pulling(hour = first, writtenAt = at(119), runsDone = 2000L, bytesDone = 2000000000L, bytes = 2000000000L)
      val movingFile =
        pulling(hour = second, writtenAt = at(119), runsDone = 3000L, bytesDone = 3000000000L, bytes = 3000000000L)
      val history = StageHistory(
        startedAtMs = Some(at(0)),
        samples = Vector(WorkSample(atMs = at(0), work = 0L), WorkSample(atMs = at(120), work = 5000000000L)),
        hours = Map(
          first -> HourTrack(progress = Some(stalledFile), silentReads = 4, stalled = true),
          second -> HourTrack(progress = Some(movingFile), silentReads = 0, stalled = false)
        )
      )
      val reading = pull(at(150)).copy(inFlight =
        Vector(
          HourReading(
            hour = first,
            startedAtMs = at(0),
            expectedRuns = 10000L,
            progress = Some(stalledFile.copy(at = at(149)))
          ),
          HourReading(
            hour = second,
            startedAtMs = at(0),
            expectedRuns = 10000L,
            progress =
              Some(movingFile.copy(at = at(149), runsDone = 4000L, bytesDone = 4000000000L, bytes = 4000000000L))
          )
        )
      )

      // 6 GB in 150 s is 40 runs of 1 MB per second. Only the 6,000 runs of the hour that moves are counted.
      val view = progressView.next(history = history, reading = reading)._2
      (view.runsPerSecond, view.secondsLeft, view.stalledHours, view.inFlight.map(_.state)) shouldBe (
        (Some(40.0), Some(150L), 1, Vector(HourState.Stalled(150000L), HourState.Normal))
      )
    }

    "give no time left when only stalled hours are left, or when nothing arrives" in {
      val stalledFile =
        pulling(hour = first, writtenAt = at(119), runsDone = 2000L, bytesDone = 2000000000L, bytes = 2000000000L)
      // The hour received its 2 GB in the first 20 seconds, and nothing in the 2 minutes since.
      val history = StageHistory(
        startedAtMs = Some(at(0)),
        samples = Vector(
          WorkSample(atMs = at(0), work = 0L),
          WorkSample(atMs = at(20), work = 2000000000L),
          WorkSample(atMs = at(120), work = 2000000000L)
        ),
        hours = Map(first -> HourTrack(progress = Some(stalledFile), silentReads = 4, stalled = true))
      )
      val stillStalled =
        HourReading(
          hour = first,
          startedAtMs = at(0),
          expectedRuns = 10000L,
          progress = Some(stalledFile.copy(at = at(149)))
        )
      // Another hour was pulled 10 seconds ago, so the speed of the last 2 minutes is not 0.
      val otherPulled = HourDone(hour = second, runs = 3000L, bytes = 3000000000L, workMs = 140000L)
      // Nothing arrives, and an hour still waits: the speed is 0, and so no time can be given.
      val nothingArrives = pull(at(150)).copy(runsWaiting = 20000L, inFlight = Vector(stillStalled))
      val onlyStalledLeft = pull(at(150)).copy(done = Vector(otherPulled), inFlight = Vector(stillStalled))

      Vector(nothingArrives, onlyStalledLeft).map { reading =>
        val view = progressView.next(history = history, reading = reading)._2
        (view.runsPerSecond.map(_ > 0.5), view.secondsLeft, view.stalledHours)
      } shouldBe Vector((Some(false), None, 1), (Some(true), None, 1))
    }

    "call an hour slow that is in flight for 2 minutes and under half the usual speed" in {
      // Two hours were pulled at 40 and 44 MB per second. The usual speed is the median of the three: 40.
      val pulled = Vector(
        HourDone(hour = first, runs = 10000L, bytes = 2400000000L, workMs = 60000L),
        HourDone(hour = second, runs = 10000L, bytes = 2640000000L, workMs = 60000L)
      )
      def state(done: Vector[HourDone], startedSecondsAgo: Long, bytes: Long): Vector[HourState] = {
        val inFlight = HourReading(
          hour = third,
          startedAtMs = at(600 - startedSecondsAgo),
          expectedRuns = 10000L,
          progress = Some(pulling(hour = third, writtenAt = at(599), runsDone = 0L, bytesDone = 0L, bytes = bytes))
        )
        val reading = pull(at(600)).copy(done = done, inFlight = Vector(inFlight))
        progressView.next(history = StageHistory.empty, reading = reading)._2.inFlight.map(_.state)
      }

      Vector(
        // 10 MB per second for 130 s: a quarter of the usual speed.
        state(done = pulled, startedSecondsAgo = 130, bytes = 1300000000L),
        // Just under half the usual speed, and exactly half.
        state(done = pulled, startedSecondsAgo = 130, bytes = 2599999999L),
        state(done = pulled, startedSecondsAgo = 130, bytes = 2600000000L),
        // Exactly 2 minutes in flight, and one second less.
        state(done = pulled, startedSecondsAgo = 120, bytes = 1200000000L),
        state(done = pulled, startedSecondsAgo = 119, bytes = 1190000000L),
        // Only two hours to compare.
        state(done = pulled.take(1), startedSecondsAgo = 130, bytes = 1300000000L)
      ).flatten shouldBe Vector(
        HourState.Slow,
        HourState.Slow,
        HourState.Normal,
        HourState.Slow,
        HourState.Normal,
        HourState.Normal
      )
    }

    "show the first word that applies of stalled, quiet and slow" in {
      val pulled = Vector(
        HourDone(hour = first, runs = 10000L, bytes = 2400000000L, workMs = 60000L),
        HourDone(hour = second, runs = 10000L, bytes = 2640000000L, workMs = 60000L)
      )
      val slowFile = pulling(hour = third, writtenAt = at(569), runsDone = 0L, bytesDone = 0L, bytes = 1300000000L)
      def state(silentReads: Int, stalled: Boolean): Vector[HourState] = {
        val history = StageHistory(
          startedAtMs = Some(at(0)),
          samples = Vector(WorkSample(atMs = at(570), work = 6340000000L)),
          hours = Map(third -> HourTrack(progress = Some(slowFile), silentReads = silentReads, stalled = stalled))
        )
        val reading = pull(at(600)).copy(
          done = pulled,
          inFlight = Vector(
            HourReading(
              hour = third,
              startedAtMs = at(470),
              expectedRuns = 10000L,
              progress = Some(slowFile.copy(at = at(599)))
            )
          )
        )
        progressView.next(history = history, reading = reading)._2.inFlight.map(_.state)
      }

      Vector(state(silentReads = 0, stalled = false), state(silentReads = 3, stalled = false)).flatten shouldBe
        Vector(HourState.Quiet(30000L), HourState.Stalled(120000L))
    }

    "measure a replay in runs, with the share of an hour from the runs its worker says it will replay" in {
      // An hour that a resumed session found finished counts as done, and is left out of the speed.
      val resumed = HourDone(hour = first, runs = 80L, bytes = 0L, workMs = 0L)
      def replayed(seconds: Long, runsDone: Long): StageReading =
        StageReading(
          stage = Stage.Replay,
          atMs = at(seconds),
          hoursTotal = 3,
          hoursFailed = 0,
          runsTotal = 2780L,
          runsWaiting = 700L,
          done = Vector(resumed),
          inFlight = Vector(
            HourReading(
              hour = second,
              startedAtMs = at(0),
              expectedRuns = 20000L,
              progress =
                Some(replaying(hour = second, writtenAt = at(seconds - 1), runsTotal = 2000L, runsDone = runsDone))
            )
          )
        )

      // The worker replays 2,000 listed runs of its 20,000. After 35 s: 700 runs is 20 runs/s, 2,000 are left.
      views(
        progressView = progressView,
        readings = Vector(replayed(seconds = 5, runsDone = 100L), replayed(seconds = 35, runsDone = 700L))
      ) shouldBe Vector(
        StageView(
          stage = Stage.Replay,
          hoursDone = 1,
          hoursTotal = 3,
          hoursFailed = 0,
          runsDone = 180L,
          runsTotal = 2780L,
          bytes = 0L,
          bytesPerSecond = 0.0,
          runsPerSecond = None,
          secondsLeft = None,
          stalledHours = 0,
          inFlight = Vector(HourView(hour = second, phase = "replaying", percent = 5, state = HourState.Normal)),
          events = Vector.empty
        ),
        StageView(
          stage = Stage.Replay,
          hoursDone = 1,
          hoursTotal = 3,
          hoursFailed = 0,
          runsDone = 780L,
          runsTotal = 2780L,
          bytes = 0L,
          bytesPerSecond = 0.0,
          runsPerSecond = Some(20.0),
          secondsLeft = Some(100L),
          stalledHours = 0,
          inFlight = Vector(HourView(hour = second, phase = "replaying", percent = 35, state = HourState.Normal)),
          events = Vector.empty
        )
      )
    }

    "never show a negative speed when a failed hour takes its bytes away again" in {
      val history = StageHistory(
        startedAtMs = Some(at(0)),
        samples = Vector(WorkSample(atMs = at(0), work = 0L), WorkSample(atMs = at(30), work = 5000000000L)),
        hours = Map.empty
      )
      val reading = oneHour(
        seconds = 60,
        progress =
          Some(pulling(hour = first, writtenAt = at(59), runsDone = 0L, bytesDone = 0L, bytes = 3000000000L))
      )

      progressView.next(history = history, reading = reading)._2.bytesPerSecond shouldBe 0.0
    }

    "keep of the earlier reads only what the next read needs" in {
      val readings = (0L to 20L).toVector.map { read =>
        oneHour(seconds = 5 + read * 30, progress = written(seconds = 5 + read * 30, runsDone = read * 100))
      }
      val history = readings.foldLeft(StageHistory.empty) { (soFar, reading) =>
        progressView.next(history = soFar, reading = reading)._1
      }

      // The last read was at 605 s. The samples of the last 2 minutes stay, and the one before them to measure from.
      history.samples.map(_.atMs) shouldBe Vector(485L, 515L, 545L, 575L, 605L).map(at)
      history.hours.keySet shouldBe Set(first)
    }
  }
}

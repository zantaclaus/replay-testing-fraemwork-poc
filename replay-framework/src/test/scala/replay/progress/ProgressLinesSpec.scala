package replay.progress

import java.util.Locale
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestLocale
import replay.TestSettings
import replay.model.HourId
import replay.model.UnitProgress
import replay.store.PackManifest

// The lines of docs/7-live-progress.md, section 7.6, are the cases here.
class ProgressLinesSpec extends AnyWordSpec with Matchers {

  private val BytesPerMb = 1024L * 1024
  private val BytesPerGb = BytesPerMb * 1024
  private val lines = new ProgressLines(TestSettings.load())
  private val withBars = new ProgressLines(TestSettings.load(Map("progressStyle" -> "bars")))

  private def hour(key: String): HourId = HourId.parse(key).toOption.get

  private def inFlight(key: String, percent: Int, state: HourState): HourView =
    HourView(hour = hour(key), phase = UnitProgress.Pulling, percent = percent, state = state)

  private def gb(size: Double): Long = math.round(size * BytesPerGb)

  // The pull of the example run at 17:25:20.
  private val pulling = StageView(
    stage = Stage.Pull,
    hoursDone = 2,
    hoursTotal = 8,
    hoursFailed = 0,
    runsDone = 48485L,
    runsTotal = 155622L,
    bytes = gb(11.6),
    bytesPerSecond = 40.0 * BytesPerMb,
    runsPerSecond = Some(224.0),
    secondsLeft = Some(478L),
    stalledHours = 0,
    inFlight = Vector(
      inFlight(key = "2026112714", percent = 80, state = HourState.Normal),
      inFlight(key = "2026112715", percent = 67, state = HourState.Normal),
      inFlight(key = "2026112716", percent = 9, state = HourState.Normal),
      inFlight(key = "2026112717", percent = 0, state = HourState.Normal)
    ),
    events = Vector.empty
  )

  // The replay of the example run at 17:34:20.
  private val replaying = StageView(
    stage = Stage.Replay,
    hoursDone = 5,
    hoursTotal = 8,
    hoursFailed = 0,
    runsDone = 105254L,
    runsTotal = 155622L,
    bytes = 0L,
    bytesPerSecond = 0.0,
    runsPerSecond = Some(282.0),
    secondsLeft = Some(179L),
    stalledHours = 0,
    inFlight = Vector(
      inFlight(key = "2026112717", percent = 85, state = HourState.Normal),
      inFlight(key = "2026112718", percent = 33, state = HourState.Normal)
    ),
    events = Vector.empty
  )

  private val manifest = PackManifest(
    schemaVersion = PackManifest.SchemaVersion,
    agent = "sample",
    hour = "2026112712",
    runs = 10254L,
    rawBytes = gb(2.334),
    packBytes = gb(0.4265),
    queries = 6L,
    syncMs = 198000L,
    createdAt = "2026-12-02T17:24:35Z"
  )

  "ProgressLines" should {
    "give the totals of a pull: hours, runs, bytes received, both speeds and the time left" in {
      lines.totals(pulling) shouldBe
        "pulling     2 of 8 hours · 48,485 of 155,622 runs (31%) · 11.6 GB of rows · 224 runs/s · 40 MB/s · about 8 min left"
    }

    "leave the speed in runs out, and say that the time left is not known, while the pull has just begun" in {
      val begun = pulling.copy(
        hoursDone = 0,
        runsDone = 0L,
        bytes = 0L,
        bytesPerSecond = 0.0,
        runsPerSecond = None,
        secondsLeft = None
      )

      lines.totals(begun) shouldBe
        "pulling     0 of 8 hours · 0 of 155,622 runs (0%) · 0.0 GB of rows · 0 MB/s · time left not known"
    }

    "give the totals of a replay without bytes" in {
      lines.totals(replaying) shouldBe
        "replaying   5 of 8 hours · 105,254 of 155,622 runs (67%) · 282 runs/s · about 3 min left"
      lines.totals(replaying.copy(hoursDone = 0, runsDone = 646L, runsPerSecond = None, secondsLeft = None)) shouldBe
        "replaying   0 of 8 hours · 646 of 155,622 runs (0%) · time left not known"
    }

    "count the failed hours on the line" in {
      lines.totals(pulling.copy(hoursFailed = 1)) shouldBe
        "pulling     2 of 8 hours · 1 failed · 48,485 of 155,622 runs (31%) · 11.6 GB of rows · 224 runs/s · " +
        "40 MB/s · about 8 min left"
    }

    "say how many hours the time left does not count because they are stalled" in {
      val oneStalled = pulling.copy(stalledHours = 1, secondsLeft = Some(240L))
      val onlyStalledLeft = pulling.copy(
        hoursDone = 7,
        runsDone = 144971L,
        bytes = gb(33.1),
        bytesPerSecond = 0.0,
        runsPerSecond = Some(0.0),
        secondsLeft = None,
        stalledHours = 1
      )

      lines.totals(oneStalled) shouldBe
        "pulling     2 of 8 hours · 48,485 of 155,622 runs (31%) · 11.6 GB of rows · 224 runs/s · 40 MB/s · " +
        "about 4 min left (1 hour stalled)"
      lines.totals(oneStalled.copy(stalledHours = 2)) should endWith("about 4 min left (2 hours stalled)")
      lines.totals(onlyStalledLeft) shouldBe
        "pulling     7 of 8 hours · 144,971 of 155,622 runs (93%) · 33.1 GB of rows · 0 runs/s · 0 MB/s · " +
        "time left not known (1 hour stalled)"
    }

    "round the time left to minutes, never under one, and give hours when it is long" in {
      def left(seconds: Long): String = lines.totals(replaying.copy(secondsLeft = Some(seconds))).split(" · ").last

      Vector(0L, 29L, 89L, 90L, 3569L, 3570L, 5100L).map(left) shouldBe Vector(
        "about 1 min left",
        "about 1 min left",
        "about 1 min left",
        "about 2 min left",
        "about 59 min left",
        "about 1 h 00 min left",
        "about 1 h 25 min left"
      )
    }

    "show every hour in flight with its share" in {
      lines.inFlight(pulling) shouldBe Vector(
        "in flight   2026112714 80% · 2026112715 67% · 2026112716 9% · 2026112717 0%"
      )
    }

    "show one word for an hour that is quiet, slow or stalled, with the time it has been silent" in {
      val states = pulling.copy(inFlight =
        Vector(
          inFlight(key = "2026112716", percent = 48, state = HourState.Quiet(30000L)),
          inFlight(key = "2026112717", percent = 41, state = HourState.Quiet(90000L)),
          inFlight(key = "2026112718", percent = 31, state = HourState.Slow),
          inFlight(key = "2026112719", percent = 13, state = HourState.Stalled(120000L)),
          inFlight(key = "2026112720", percent = 2, state = HourState.Stalled(3900000L))
        )
      )

      lines.inFlight(states) shouldBe Vector(
        "in flight   2026112716 48% quiet 30 s · 2026112717 41% quiet 1m 30s · 2026112718 31% slow · " +
          "2026112719 13% STALLED 2m 00s · 2026112720 2% STALLED 1h 05m"
      )
      // With bars, the word of an hour stands after its share.
      withBars.inFlight(states) shouldBe Vector(
        "in flight   2026112716 [#########...........]  48% quiet 30 s",
        "in flight   2026112717 [########............]  41% quiet 1m 30s",
        "in flight   2026112718 [######..............]  31% slow",
        "in flight   2026112719 [##..................]  13% STALLED 2m 00s",
        "in flight   2026112720 [....................]   2% STALLED 1h 05m"
      )
    }

    "show the phase instead of the share while an hour starts or finishes" in {
      val phases = pulling.copy(inFlight =
        Vector(
          HourView(hour = hour("2026112716"), phase = "starting", percent = 0, state = HourState.Normal),
          HourView(hour = hour("2026112717"), phase = "starting", percent = 0, state = HourState.Quiet(30000L)),
          HourView(hour = hour("2026112718"), phase = "finishing", percent = 99, state = HourState.Normal),
          HourView(hour = hour("2026112719"), phase = "replaying", percent = 7, state = HourState.Normal)
        )
      )

      lines.inFlight(phases) shouldBe Vector(
        "in flight   2026112716 starting · 2026112717 starting quiet 30 s · 2026112718 finishing · 2026112719 7%"
      )
      withBars.inFlight(phases) shouldBe Vector(
        "in flight   2026112716 [....................] starting",
        "in flight   2026112717 [....................] starting quiet 30 s",
        "in flight   2026112718 [###################.] finishing",
        "in flight   2026112719 [#...................]   7%"
      )
    }

    "have no line of hours in flight when none is" in {
      lines.inFlight(pulling.copy(inFlight = Vector.empty)) shouldBe Vector.empty
      withBars.inFlight(pulling.copy(inFlight = Vector.empty)) shouldBe Vector.empty
    }

    "give every hour in flight a line of its own with a bar, when bars are asked for" in {
      // A bar has 20 places and is rounded down like the share: 80% fills 16, 9% fills 1, 0% and 4% fill none.
      val low =
        pulling.copy(inFlight = pulling.inFlight :+ inFlight(key = "2026112718", percent = 4, state = HourState.Normal))

      withBars.inFlight(low) shouldBe Vector(
        "in flight   2026112714 [################....]  80%",
        "in flight   2026112715 [#############.......]  67%",
        "in flight   2026112716 [#...................]   9%",
        "in flight   2026112717 [....................]   0%",
        "in flight   2026112718 [....................]   4%"
      )
      withBars.totals(pulling) shouldBe lines.totals(pulling)
    }

    "say that an hour is pulled: its place, its runs, its rows before and after compression, and its time" in {
      lines.pulled(hour = hour("2026112712"), manifest = manifest, order = 1, total = 8) shouldBe
        "hour 2026112712 pulled (1/8) · 10,254 runs · 2.33 GB of rows into 0.43 GB (5.5x) · 3m 18s"
    }

    "give a small hour in MB" in {
      val small = manifest.copy(runs = 50L, rawBytes = 1258291L, packBytes = 314573L, syncMs = 2400L)

      lines.pulled(hour = hour("2026112712"), manifest = small, order = 2, total = 3) shouldBe
        "hour 2026112712 pulled (2/3) · 50 runs · 1.2 MB of rows into 0.3 MB (4.0x) · 2 s"
    }

    "warn about a stalled hour, and say on which side the silence is" in {
      val stalled = HourStalled(
        stage = Stage.Pull,
        hour = hour("2026112716"),
        silentMs = 120000L,
        runsDone = 10000L,
        runsTotal = 20651L,
        answers = true
      )

      lines.stalled(stalled) shouldBe
        "hour 2026112716 pull STALLED · no new data for 2m 00s at 10,000 of 20,651 runs · " +
        "the worker answers, the warehouse sends nothing · the tool keeps waiting"
      lines.stalled(stalled.copy(stage = Stage.Replay)) shouldBe
        "hour 2026112716 replay STALLED · no new data for 2m 00s at 10,000 of 20,651 runs · " +
        "the worker answers, no run ends · the tool keeps waiting"
      lines.stalled(stalled.copy(answers = false)) shouldBe
        "hour 2026112716 pull STALLED · no new data for 2m 00s at 10,000 of 20,651 runs · " +
        "the worker does not answer · the tool keeps waiting"
    }

    "say that a stalled hour moves again, and after how long" in {
      lines.movesAgain(HourMovesAgain(stage = Stage.Pull, hour = hour("2026112716"), silentMs = 180000L)) shouldBe
        "hour 2026112716 pull moves again after 3m 00s without data"
    }

    "say how far the count of the pre-check is" in {
      lines.counting(hoursCounted = 112, hoursTotal = 295, runs = 1974300L) shouldBe
        "pre-checks  counting runs · 112 of 295 hours · 1,974,300 runs so far"
    }

    "write the same lines on a machine that is set to another language" in {
      TestLocale.under(Locale.GERMANY)(Vector(
        lines.totals(pulling),
        lines.pulled(
          hour = hour("2026112712"),
          manifest = manifest,
          order = 1,
          total = 8
        )
      )) shouldBe Vector(
        "pulling     2 of 8 hours · 48,485 of 155,622 runs (31%) · 11.6 GB of rows · 224 runs/s · 40 MB/s · about 8 min left",
        "hour 2026112712 pulled (1/8) · 10,254 runs · 2.33 GB of rows into 0.43 GB (5.5x) · 3m 18s"
      )
    }
  }
}

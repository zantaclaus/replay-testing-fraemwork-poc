package replay.progress

import java.util.Locale
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestLocale
import replay.TestSettings
import replay.model.HourId
import replay.model.UnitProgress

// The screens of docs/7-live-progress.md, section 7.12, are the cases here.
class ProgressPanelSpec extends AnyWordSpec with Matchers {

  private val BytesPerGb = 1024L * 1024 * 1024
  private val BytesPerMb = 1024L * 1024
  private val panel = new ProgressPanel(replaySettings = TestSettings.load(), progressLines = new ProgressLines())

  // The session began at 08:51:12 in the production zone, which is UTC here.
  private val Began = 1796287872000L
  private val Rule = "-" * 110

  private def hour(key: String): HourId = HourId.parse(key).toOption.get

  private def hours(from: String, until: String): Vector[HourId] = HourId.range(from = hour(from), until = hour(until))

  // A moment of the session, in seconds after it began.
  private def at(seconds: Long): Long = Began + seconds * 1000

  private def inFlight(key: String, percent: Int, runsDone: Long, runsTotal: Long, state: HourState): HourView =
    HourView(
      hour = hour(key),
      phase = UnitProgress.Pulling,
      percent = percent,
      runsDone = runsDone,
      runsTotal = runsTotal,
      state = state
    )

  private def stage(view: StageView, planned: Vector[HourId], done: Vector[HourId]): PanelStage =
    PanelStage(view = view, planned = planned.toSet, done = done.toSet, failed = Set.empty)

  private val window = hours(from = "2026112712", until = "2026112720")
  private val firstFour = window.take(4)

  // The pull of the example run at 08:59:49: four hours are pulled, four are in flight, and one of them is stalled.
  private val pulling = StageView(
    stage = Stage.Pull,
    hoursDone = 4,
    hoursTotal = 8,
    hoursFailed = 0,
    runsDone = 101089L,
    runsTotal = 155622L,
    bytes = math.round(23.2 * BytesPerGb),
    bytesPerSecond = 35.0 * BytesPerMb,
    runsPerSecond = Some(158.0),
    secondsLeft = Some(300L),
    stalledHours = 1,
    inFlight = Vector(
      inFlight(
        key = "2026112716",
        percent = 48,
        runsDone = 10000L,
        runsTotal = 20651L,
        state = HourState.Stalled(120000L)
      ),
      inFlight(key = "2026112717", percent = 58, runsDone = 14000L, runsTotal = 23821L, state = HourState.Normal),
      inFlight(key = "2026112718", percent = 44, runsDone = 12000L, runsTotal = 27166L, state = HourState.Normal),
      inFlight(key = "2026112719", percent = 34, runsDone = 10000L, runsTotal = 28895L, state = HourState.Normal)
    ),
    events = Vector.empty
  )

  // Its replay at that moment: the four pulled hours are replayed, and no replay worker runs.
  private val replaying = StageView(
    stage = Stage.Replay,
    hoursDone = 4,
    hoursTotal = 8,
    hoursFailed = 0,
    runsDone = 55089L,
    runsTotal = 155622L,
    bytes = 0L,
    bytesPerSecond = 0.0,
    runsPerSecond = Some(237.0),
    secondsLeft = Some(420L),
    stalledHours = 0,
    inFlight = Vector.empty,
    events = Vector.empty
  )

  private val replay = PanelState(
    session = "20261203-085112-0390",
    window = window,
    startedAtMs = Began,
    atMs = at(517),
    pull = stage(view = pulling, planned = window, done = firstFour),
    replay = stage(view = replaying, planned = window, done = firstFour),
    changes = Vector(
      PanelChange(
        atMs = at(517),
        text = "hour 2026112716 pull STALLED · no new data for 2m 00s at 10,000 of 20,651 runs · " +
          "the worker answers, the warehouse sends nothing · the tool keeps waiting"
      ),
      PanelChange(
        atMs = at(502),
        text = "hour 2026112715 done (4/8) · 55,089 runs · match 96.08% · expected difference 1.54% · " +
          "mismatch 1.60% · couldn't replay 0.77%"
      ),
      PanelChange(
        atMs = at(407),
        text = "hour 2026112714 done (3/8) · 37,413 runs · match 96.13% · expected difference 1.57% · " +
          "mismatch 1.56% · couldn't replay 0.74%"
      )
    ),
    ended = false
  )

  // A stage of a session that only pulls: it has no hour to replay.
  private val noReplay = stage(
    view = replaying.copy(hoursDone = 0, hoursTotal = 0, runsDone = 0L, runsTotal = 0L, runsPerSecond = None),
    planned = Vector.empty,
    done = Vector.empty
  )

  "ProgressPanel" should {
    "show a replay on one screen: both stages, the hours in flight, the last changes and the map of the window. " +
      "A replay whose hours are all still to pull waits for the pull" in {
        panel.screen(replay) shouldBe Vector(
          "session 20261203-085112-0390 · 2026112712 to 2026112720 (8 hours)                            08:59:49 · 8m 37s",
          Rule,
          "pulling     [############........]  64%   about 5 min left (1 hour stalled) · 158 runs/s · 35 MB/s",
          "            4 of 8 hours · 101,089 of 155,622 runs (64%) · 23.2 GB of rows",
          "in flight   2026112716 [#########...........]  48%   10,000 of 20,651 runs   STALLED 2m 00s",
          "            2026112717 [###########.........]  58%   14,000 of 23,821 runs",
          "            2026112718 [########............]  44%   12,000 of 27,166 runs",
          "            2026112719 [######..............]  34%   10,000 of 28,895 runs",
          "",
          "replaying   [#######.............]  35%   waiting for the pull",
          "            4 of 8 hours · 55,089 of 155,622 runs (35%)",
          "",
          "changes     08:59:49  hour 2026112716 pull STALLED · no new data for 2m 00s at 10,000 of 20,651 runs · the wor",
          "            08:59:34  hour 2026112715 done (4/8) · 55,089 runs · match 96.08% · expected difference 1.54% · mi",
          "            08:57:59  hour 2026112714 done (3/8) · 37,413 runs · match 96.13% · expected difference 1.57% · mi",
          "",
          "hours       00     06     12     18",
          "20261127                  ####!p pp",
          "            # replayed   r replaying   = in the store   p pulling   . waiting   ! stalled   x failed"
        )
      }

    "show a session that only pulls without a replay, with the words of its phases and its own marks" in {
      val sixHours = hours(from = "2026112712", until = "2026112718")
      val pullOnly = pulling.copy(
        hoursDone = 1,
        hoursTotal = 5,
        runsDone = 4500L,
        runsTotal = 15000L,
        bytes = math.round(0.2 * BytesPerGb),
        bytesPerSecond = 1.4 * BytesPerMb,
        runsPerSecond = None,
        secondsLeft = None,
        stalledHours = 0,
        inFlight = Vector(
          inFlight(key = "2026112714", percent = 33, runsDone = 1000L, runsTotal = 3000L, state = HourState.Slow),
          inFlight(key = "2026112715", percent = 0, runsDone = 0L, runsTotal = 3000L, state = HourState.Quiet(30000L))
            .copy(phase = UnitProgress.Starting),
          inFlight(key = "2026112716", percent = 99, runsDone = 12500L, runsTotal = 12500L, state = HourState.Normal)
            .copy(phase = UnitProgress.Finishing)
        )
      )
      val state = replay.copy(
        session = "sync-20261203-085112-5a1c",
        window = sixHours,
        atMs = at(45),
        // The first hour was in the store before the session, and the second is pulled.
        pull = stage(view = pullOnly, planned = sixHours.drop(1), done = sixHours.slice(1, 2)),
        replay = noReplay,
        changes = Vector.empty
      )

      panel.screen(state) shouldBe Vector(
        "session sync-20261203-085112-5a1c · 2026112712 to 2026112718 (6 hours)                         08:51:57 · 45 s",
        Rule,
        "pulling     [######..............]  30%   time left not known · 1 MB/s",
        "            1 of 5 hours · 4,500 of 15,000 runs (30%) · 0.2 GB of rows",
        "in flight   2026112714 [######..............]  33%   1,000 of 3,000 runs     slow",
        "            2026112715 [....................]   0%   0 of 3,000 runs         starting · quiet 30 s",
        "            2026112716 [###################.]  99%   12,500 of 12,500 runs   finishing",
        "",
        "changes     none yet",
        "",
        "hours       00     06     12     18",
        "20261127                  ##ppp.",
        "            # in the store   p pulling   . waiting   ! stalled   x failed"
      )
    }

    "leave a stage out that has nothing to do, say that a stage is done, and mark what the replay works on" in {
      val warm = replay.copy(
        // Every hour was in the store before the session.
        pull = stage(
          view = pulling.copy(hoursTotal = 0, inFlight = Vector.empty),
          planned = Vector.empty,
          done = Vector.empty
        ),
        replay = stage(
          view = replaying.copy(inFlight =
            Vector(
              inFlight(key = "2026112716", percent = 12, runsDone = 2500L, runsTotal = 20651L, state = HourState.Normal)
                .copy(phase = UnitProgress.Replaying),
              inFlight(
                key = "2026112717",
                percent = 3,
                runsDone = 800L,
                runsTotal = 23821L,
                state = HourState.Stalled(150000L)
              ).copy(phase = UnitProgress.Replaying)
            )
          ),
          planned = window,
          done = firstFour
        ),
        changes = Vector.empty
      )
      val allDone = replay.copy(
        pull = stage(
          view = pulling.copy(hoursDone = 8, runsDone = 155622L, inFlight = Vector.empty),
          planned = window,
          done = window
        ),
        replay = stage(
          view = replaying.copy(hoursDone = 7, hoursFailed = 1, runsDone = 126727L),
          planned = window,
          done = window.take(7)
        ).copy(failed = Set(window.last)),
        changes = Vector.empty
      )

      panel.screen(warm).drop(2) shouldBe Vector(
        "replaying   [#######.............]  35%   about 7 min left · 237 runs/s",
        "            4 of 8 hours · 55,089 of 155,622 runs (35%)",
        "in flight   2026112716 [##..................]  12%   2,500 of 20,651 runs",
        "            2026112717 [....................]   3%   800 of 23,821 runs     STALLED 2m 30s",
        "",
        "changes     none yet",
        "",
        "hours       00     06     12     18",
        "20261127                  ####r! ==",
        "            # replayed   r replaying   = in the store   p pulling   . waiting   ! stalled   x failed"
      )
      panel.screen(allDone).slice(2, 7) shouldBe Vector(
        "pulling     [####################] 100%   done",
        "            8 of 8 hours · 155,622 of 155,622 runs (100%) · 23.2 GB of rows",
        "",
        "replaying   [################....]  81%   done",
        "            7 of 8 hours · 1 failed · 126,727 of 155,622 runs (81%)"
      )
      panel.screen(allDone).takeRight(3) shouldBe Vector(
        "hours       00     06     12     18",
        "20261127                  ###### #x",
        "            # replayed   r replaying   = in the store   p pulling   . waiting   ! stalled   x failed"
      )
    }

    "give the time left of a replay that has an hour of its own to work on, also while other hours are pulled" in {
      // Hour 2026112716 is pulled, and its replay is in flight.
      val working = replay.copy(
        pull = stage(
          view = pulling.copy(hoursDone = 5, stalledHours = 0, inFlight = pulling.inFlight.drop(1)),
          planned = window,
          done = window.take(5)
        ),
        replay = stage(
          view = replaying.copy(inFlight =
            Vector(
              inFlight(key = "2026112716", percent = 12, runsDone = 2500L, runsTotal = 20651L, state = HourState.Normal)
                .copy(phase = UnitProgress.Replaying)
            )
          ),
          planned = window,
          done = firstFour
        )
      )
      // The same moment a little earlier: the worker of that replay has not started yet.
      val about = working.copy(replay = stage(view = replaying, planned = window, done = firstFour))

      panel.screen(working).slice(8, 11) shouldBe Vector(
        "replaying   [#######.............]  35%   about 7 min left · 237 runs/s",
        "            4 of 8 hours · 55,089 of 155,622 runs (35%)",
        "in flight   2026112716 [##..................]  12%   2,500 of 20,651 runs"
      )
      panel.screen(about).slice(8, 10) shouldBe Vector(
        "replaying   [#######.............]  35%   about 7 min left · 237 runs/s",
        "            4 of 8 hours · 55,089 of 155,622 runs (35%)"
      )
    }

    "not let a replay wait for a pull that failed" in {
      // The pull of the last four hours failed, and so did their replay: nothing is left on either side.
      val failed = replay.copy(
        pull = stage(
          view = pulling.copy(hoursFailed = 4, stalledHours = 0, inFlight = Vector.empty),
          planned = window,
          done = firstFour
        ).copy(failed = window.drop(4).toSet),
        replay = stage(view = replaying.copy(hoursFailed = 4), planned = window, done = firstFour)
          .copy(failed = window.drop(4).toSet)
      )

      panel.screen(failed).slice(2, 7) shouldBe Vector(
        "pulling     [############........]  64%   done",
        "            4 of 8 hours · 4 failed · 101,089 of 155,622 runs (64%) · 23.2 GB of rows",
        "",
        "replaying   [#######.............]  35%   done",
        "            4 of 8 hours · 4 failed · 55,089 of 155,622 runs (35%)"
      )
    }

    "mark an hour whose pull failed, and the hours that wait for their pull" in {
      val failed = replay.copy(pull =
        stage(view = pulling.copy(inFlight = pulling.inFlight.take(2)), planned = window, done = firstFour)
          .copy(failed = Set(hour("2026112719")))
      )

      panel.screen(failed).takeRight(2).head shouldBe "20261127                  ####!p .x"
    }

    "give every day of the window a row, and 14 days at most: those from the first day that is not finished" in {
      val twoDays = hours(from = "2026112722", until = "2026112902")
      val short = replay.copy(
        window = twoDays,
        pull = stage(view = pulling.copy(inFlight = Vector.empty), planned = twoDays, done = twoDays.take(3)),
        replay = stage(view = replaying, planned = twoDays, done = twoDays.take(2))
      )
      val twentyDays = hours(from = "2026111000", until = "2026113000")
      val long = replay.copy(
        window = twentyDays,
        // The first two days and three hours are replayed. Nothing has to be pulled.
        pull = stage(view = pulling.copy(inFlight = Vector.empty), planned = Vector.empty, done = Vector.empty),
        replay = stage(view = replaying, planned = twentyDays, done = twentyDays.take(51))
      )
      val longMap = panel.screen(long).dropWhile(line => !line.startsWith("hours"))
      val nearlyDone = long.copy(replay = stage(view = replaying, planned = twentyDays, done = twentyDays.dropRight(1)))

      panel.screen(short).takeRight(5) shouldBe Vector(
        "hours       00     06     12     18",
        "20261127                             ##",
        "20261128    =..... ...... ...... ......",
        "20261129    ..",
        "            # replayed   r replaying   = in the store   p pulling   . waiting   ! stalled   x failed"
      )
      longMap.head shouldBe "hours       00     06     12     18       days 3 to 16 of 20"
      longMap.slice(1, 3) shouldBe Vector(
        "20261112    ###=== ====== ====== ======",
        "20261113    ====== ====== ====== ======"
      )
      longMap.size shouldBe 16
      longMap(14) shouldBe "20261125    ====== ====== ====== ======"
      // Near the end the map still has its 14 rows: the last 14 days.
      panel.screen(nearlyDone).dropWhile(line => !line.startsWith("hours")).slice(0, 2) shouldBe Vector(
        "hours       00     06     12     18       days 7 to 20 of 20",
        "20261116    ###### ###### ###### ######"
      )
    }

    "end the last screen of a session with a line that says so, and know such a screen again" in {
      val last = panel.screen(replay.copy(atMs = at(1122), ended = true))

      last.takeRight(2) shouldBe Vector("", "ended       09:09:54 · the session ran for 18m 42s")
      panel.ended(last) shouldBe true
      panel.ended(panel.screen(replay)) shouldBe false
      panel.ended(Vector.empty) shouldBe false
    }

    "cut every line at 110 characters, and keep the time of the screen in the first line" in {
      val wide = replay.copy(session = "a-session-with-a-very-long-name-" * 4, window = window.take(1))
      val screen = panel.screen(wide)

      screen.map(_.length).max shouldBe 110
      screen.head shouldBe
        "session a-session-with-a-very-long-name-a-session-with-a-very-long-name-a-session-with-a-ver " +
        "08:59:49 · 8m 37s"
    }

    "count one hour as one hour" in {
      val one = replay.copy(window = window.take(1))

      panel.screen(one).head should startWith("session 20261203-085112-0390 · 2026112712 to 2026112713 (1 hour) ")
    }

    "write the same screen on a machine that is set to another language" in {
      TestLocale.under(Locale.GERMANY)(panel.screen(replay)) shouldBe panel.screen(replay)
    }
  }
}

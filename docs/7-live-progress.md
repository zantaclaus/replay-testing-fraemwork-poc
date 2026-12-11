# 7. Live progress for the pull

This document is the design of the live progress (R16). The design is built. Section 7.8 lists the classes, section 7.9 says how to try it, and section 7.11 says where the code differs from the first version of this design.

Section 7.12 is the design of the live panel: a second view of the same progress, on one screen that is drawn again in place, on the terminal of the session. It is built too, and it has its own lists of classes and specs.

It answers one question: **what does the engineer see while data streams from the warehouse?** It covers the commands `replay` and `replaySync`.

Read [2-architecture.md, section 2.4](2-architecture.md#24-process-model) first for the process model: one scheduler JVM, and one worker JVM for each step of each hour.

The design in short:

- **Workers report counts.** Every worker writes a small file every 2 seconds: the rows, bytes and runs it has so far.
- **The scheduler prints them.** Every 30 seconds it reads these files and prints the totals of the pull, and a line with a bar for every hour in flight. The first lines come after 5 seconds.
- **Silence gets a name.** An hour with no new data for 2 minutes is reported as `STALLED`, with the time it has been silent. The tool reports it and does not stop it.
- **The constraints hold.** Whole lines only, counts only (S2), and no new warehouse query (N2).
- **One screen, with two Gradle flags.** A session that is started with `./gradlew -q --console=plain` shows the same progress as one screen, which it draws again in place on its own terminal every second. Its lines then go to a file (section 7.12).
- **The size of the change, without the panel:** 7 new source files, 13 changed classes, 4 settings, one new requirement (R16). The interface to the warehouse does not change.

## 7.1 The problem

This section describes the tool before the change.

### What the console showed before

This is a real run of `replay` over 8 hours on a cold store, before the change. It ran on the stand-in warehouse with made-up data, with the source model in real time (`-Preplay.mock.sourceModel.timeScale=1`), on a machine with 4 cores. Only the paths are shortened.

```text
17:21:13 INFO    replay      session 20261202-172113-b783 · agent sample · 2026112712 to 2026112720 (8 hours)
17:21:15 INFO    pre-checks  zone UTC · data root /tmp/replay-data · wiring and rules OK
17:21:15 INFO    store       0 hours already local · 8 hours to pull (155,622 runs, about 8.0 GB) · 59 GB free · 4 queries · 2 replay workers
17:25:38 INFO    hour 2026112712 done (1/8) · 10,254 runs · match 95.95% · expected difference 1.67% · mismatch 1.56% · couldn't replay 0.82%
17:26:26 INFO    hour 2026112713 done (2/8) · 22,485 runs · match 96.07% · expected difference 1.60% · mismatch 1.61% · couldn't replay 0.72%
17:27:27 INFO    hour 2026112714 done (3/8) · 37,413 runs · match 96.13% · expected difference 1.57% · mismatch 1.56% · couldn't replay 0.74%
17:28:40 INFO    hour 2026112715 done (4/8) · 55,089 runs · match 96.08% · expected difference 1.54% · mismatch 1.60% · couldn't replay 0.77%
17:33:07 INFO    hour 2026112716 done (5/8) · 75,740 runs · match 96.07% · expected difference 1.54% · mismatch 1.63% · couldn't replay 0.76%
17:36:16 INFO    hour 2026112717 done (6/8) · 99,561 runs · match 96.01% · expected difference 1.56% · mismatch 1.67% · couldn't replay 0.77%
17:36:16 INFO    hour 2026112718 done (7/8) · 126,727 runs · match 95.99% · expected difference 1.56% · mismatch 1.68% · couldn't replay 0.77%
17:38:00 INFO    hour 2026112719 done (8/8) · 155,622 runs · match 95.96% · expected difference 1.59% · mismatch 1.69% · couldn't replay 0.75%
17:38:00 INFO    result      155,622 recorded runs · Match 149,334 (95.96%) · Expected difference 2,482 (1.59%) · Mismatch 2,637 (1.69%) · Couldn't replay 1,169 (0.75%)
17:38:00 INFO    groups      9 reasons for runs that are not a Match
17:38:00 INFO    coverage    no verdict (the window is 0 full days, at least 3 are needed) · 75 of 78 lines reached · 3 gaps
17:38:00 INFO    peak        Process memory of all JVMs 2,432 MB · Heap of the scheduler 26 MB · Largest heap of a worker 259 MB · Disk under the data root 6,638 MB
17:38:00 INFO    time        1007.2 s wall · sync 2690.3 s · replay 1032.4 s (summed over workers)
17:38:00 INFO    report      sample-agent/build/reports/replay/20261202-172113-b783/report.html
```

- **4 minutes 23 seconds with no line** after the `store` line. In that time the tool pulled two complete hours and about 12 GB of rows. The console showed none of it.
- **4 minutes 27 seconds with no line** between the hours 15 and 16.
- **The line of hour 17 came 92 seconds late.** Its replay ended at 17:34:44, which is the time of its `unit.json`. The line came at 17:36:16.
- **The step logs do not help.** `sync.log` and `replay.log` of every hour held nothing from the tool.
- **This run is fast.** The source model has no drift here. In office hours the real warehouse is 2 to 4 times slower ([0-requirements.md, section 3.3](0-requirements.md#33-observed-source-behaviour)), and so are the silences.

### Why it was silent

1. **The line was written too late.** `Scheduler.run` printed `hour ... done` only when an hour was both pulled and replayed. `Scheduler.syncOnly` printed `hour ... in the store` only when the pack was complete.
2. **The workers do not speak to the console.** `WorkerLauncher` sends the output of a worker JVM to its step log. And the sync worker logged nothing while it pulled.
3. **The scheduler knew nothing about a worker that ran.** It waited in `Process.waitFor()`. It read `unit.json` and the exit code, and both exist only at the end.
4. **A `done` line could wait for a free replay worker.** `Scheduler.run` printed the line as one more task on the replay queue. When all replay workers were busy, the line waited behind them. That is the 92 seconds of hour 17.

Three more gaps belonged to the same problem:

- **The pre-check was silent too.** It counts the runs of every hour to pull, one query per hour and 4 at a time. For 14 days that is 336 queries with no line in between.
- **Nothing ends a worker that hangs.** `Process.waitFor()` has no limit. The query timeout (`replay.warehouse.queryTimeoutSeconds`, 600 s) ends a query that the driver can still cancel. It may not help when the connection itself is dead. This design makes such a worker visible. It does not end it (D19).
- **The journey promised a line that was never built.** [1-user-journey.md, section 1.4](1-user-journey.md#step-1-ask-the-question-first-full-replay) showed a `progress` line. It had no speed, no time left and no hours in flight. The lines of this design have replaced it.

Gradle's own status line shows that the task runs, and for how long. It cannot say whether the pull moves.

## 7.2 What the engineer must be able to see

| Question | What answers it on the console |
|---|---|
| Is it working at all? | A totals line and the lines of the hours in flight, at least every 30 seconds. `MB/s` counts the bytes of the last 30 seconds, and bytes arrive row by row |
| How far is it? | Hours pulled of hours to pull. Runs pulled of the runs the pre-check counted, with a percentage. Bytes received |
| How fast is it, and how long will it take? | Runs per second, MB per second, and an estimate of the time left |
| Which hours are in flight? | Each hour that is being pulled has a line of its own, with a bar and its percentage |
| Is it slow, or is it stuck? | A slow pull still moves: its numbers grow, only more slowly. A stuck pull does not move: the hour is marked `quiet` and then `STALLED`, with the time it has been silent. A stalled hour gets a warning line that says where the silence is |

## 7.3 What is known without a new query

The progress must not add load to the warehouse (N2). Everything it needs is already on the laptop:

| What the console needs | Where it comes from | New query |
|---|---|---|
| The hours to pull, and how many are done | The scheduler starts and ends every worker | No |
| The runs to expect in each hour | The pre-check has counted them (R14): `WindowPlan.runsToSync` | No |
| The runs pulled so far | The sync worker: `PackAssembler` writes the runs of a batch to the pack when the batch is complete | No |
| The rows and bytes received so far | The sync worker: every row passes through `PackAssembler`, which already adds up the bytes | No |
| When data last arrived | The sync worker | No |
| The runs to replay, and those replayed so far | The replay worker: the pack it reads, and the loop over the runs in `HourReplay` | No |
| The bytes to expect | Nobody knows them. To ask the warehouse for sizes would be a new and costly query. An estimate from the run count would only repeat the percentage of the runs. So the console shows the bytes received, and no total | No |

## 7.4 Decisions

The decisions of this design are in [3-decisions.md](3-decisions.md), each with the options that were considered and their pros and cons.

| Decision | Question | Choice |
|---|---|---|
| [D16](3-decisions.md#d16-how-the-progress-of-a-worker-reaches-the-console) | How does the progress of a worker reach the console? | The worker writes a small progress file, and the scheduler reads it on a timer |
| [D17](3-decisions.md#d17-what-the-console-prints-and-when) | What does the console print, and when? | On a timer: a totals line, and a line with a bar for every hour in flight. At once: a line when something changes. Every 30 seconds, the first lines after 5 seconds |
| [D18](3-decisions.md#d18-how-slow-and-stalled-are-told-apart) | How are slow and stalled told apart? | Fixed limits, one setting each. Stalled: no new data for 2 minutes. Slow: under half the speed of the other hours |
| [D19](3-decisions.md#d19-what-the-tool-does-about-a-stalled-hour) | What does the tool do about a stalled hour? | It only reports it. What ends a stalled hour stays as it was |
| [D20](3-decisions.md#d20-how-a-live-panel-reaches-the-screen) | How does a live panel reach the screen? | The session draws it on its own terminal, when Gradle is started with `-q --console=plain`. Its lines then go to a file (section 7.12) |

## 7.5 The design

### The path of a number

```
 sync worker JVM (one per hour)                       scheduler JVM                             console
 +--------------------------------+                   +-----------------------------------+
 | RunSource -> PackAssembler     |                   | ProgressReporter   timer, 30 s    |
 |   counts every row and batch   |                   |   ProgressReader   read the files |
 |            |                   |   units/<hour>/   |   ProgressView     speed, time    |     pulling    2 of 8 hours ...
 |            v                   | sync-progress.json|                    left, states   | --> in flight  2026112714 [####...
 | WorkerProgress  timer, 2 s ----+-----------------> |   ProgressLines    numbers to     |     hour 2026112716 pull STALLED ...
 |                                |  (replaced in     |                    text           |
 +--------------------------------+   one step)       |                                   |
                                                      +-----------------------------------+
```

A replay worker does the same with `replay-progress.json`.

### What a worker reports

The file holds counts, an hour key and fixed words. It has no field for free text.

| Field | Meaning in a sync worker | In a replay worker |
|---|---|---|
| `step`, `hour`, `pid` | Which worker wrote the file | The same |
| `at` | When it was written | The same |
| `phase` | `starting`, `pulling`, `finishing` (manifest, move into the store) | `starting`, `replaying`, `finishing` |
| `runsTotal` | 0. The scheduler has the count of the pre-check | The runs this worker will replay |
| `runsDone` | Runs written to the pack | Runs replayed |
| `bytesDone` | Payload bytes of those runs | 0 |
| `rows` | Rows received, from both tables | 0 |
| `bytes` | Payload bytes received | 0 |

```json
{"step":"sync","hour":"2026112716","pid":48211,"at":1796232430000,"phase":"pulling","runsTotal":0,"runsDone":8000,"bytesDone":1960488960,"rows":61204,"bytes":2172649472}
```

- **Written in one step.** The worker writes a new file and moves it over the old one, as `PackWriter` does with a pack. The scheduler never reads half a file.
- **Written every 2 seconds, also when nothing changed.** So a fresh `at` means that the worker JVM is alive. A step to the next phase is written at once.
- **`pid` guards against an old file.** After a resume, a file of the earlier worker may still lie there. The scheduler knows the process it started and ignores a file with another `pid`.
- **Runs move per batch, bytes move per row.** A run counts when its batch is complete, because only then is it in the pack. So `runsDone` moves in steps of the batch size, and `bytes` moves all the time. The console uses each for what it is good at.

### What the scheduler works out

| Number on the console | Rule |
|---|---|
| Hours | Sync workers that ended well, of the hours to pull. An hour that was in the store already is not counted. A failed hour is counted on the line: `5 of 8 hours · 1 failed` |
| Runs | The runs of the packs pulled in this session, plus `runsDone` of every pull in flight. The total is the pre-check's count. An hour that is pulled counts with the runs its pack really has, so the two numbers are equal at the end |
| GB of rows | Payload bytes received, before compression: packs pulled, plus pulls in flight |
| MB/s | Bytes received since the line before, divided by the time since then. This is the number that shows the pull is alive right now |
| runs/s | The bytes received in the last 2 minutes, counted in runs, per second. A run counts as the average size of the runs written so far in this session (`bytesDone` by `runsDone`) |
| Time left | Runs still to pull, divided by runs/s. It is shown with runs/s, once the stage has run for 30 seconds and the first batch is written. Before that, and when the speed is under 0.5 runs/s, the line says `time left not known`. It is given in whole minutes, and from one hour on as `about 4 h 23 min left` |
| An hour in flight | Its key and the share of its runs that is done: `runsDone` of the pre-check's count for a pull, of `runsTotal` for a replay. The share is shown twice: as a bar of 20 places and as a number. Both are rounded down, so an hour never shows 100% or a full bar before it is done. Instead of the number it shows `starting` while the worker has not reported yet, and `finishing` in that phase |

- **The speed is measured in bytes and shown in runs.** Runs are written a batch at a time. A speed that counts written runs is 0 for half a minute and then jumps, and in the first minutes it is far too low. Bytes do not have that problem.
- **Time left is an estimate.** It assumes the speed of the last 2 minutes. The last hours of a window run with fewer than 4 streams, so the end can differ.
- **A stalled hour is left out of the time left,** and the line says so: `about 4 min left (1 hour stalled)`. When only stalled hours remain, it says `time left not known (1 hour stalled)`.
- **The replay has the same numbers, without bytes.** Its speed is the runs replayed in the last 2 minutes, per second. Hours that a resumed session finds finished count as replayed from the start.
- **A rest is left out of the speed.** A stage rests while none of its hours is in flight: a replay that has replayed every pulled hour waits for the pull. When it works again, its speed is measured from that moment, and for the first 30 seconds the time left is not known. A speed over the last 2 minutes, with the rest in them, would be far too low. This rule came with the live panel (section 7.12).
- **One printer.** The reporter prints every progress line and every hour line, one after the other. So the lines of a heartbeat always stay together.

### Slow and stalled

"Data" means: a row received, a batch written or a step to the next phase for a pull, and a run replayed for a replay. The scheduler compares the file of each hour with the one it read 30 seconds before.

| State | Rule | Shown after the bar | What the tool does |
|---|---|---|---|
| Normal | New data since the line before | `62%` | Nothing |
| Quiet | No new data since the line before, for less than 2 minutes | `62% quiet 30 s` | Nothing. A query that starts is silent for a while |
| Slow | In flight for 2 minutes or more, and under half the usual speed. The speed of an hour is its MB received per second since it began. Usual is the median over the hours of this session, pulled or in flight. With fewer than 3 hours to compare, no hour is called slow | `62% slow` | Nothing. The time left already counts it |
| Stalled | No new data for `stalledAfterSeconds` (2 minutes) | `62% STALLED 2m 00s`, and one warning line | Keeps waiting, and keeps showing how long the hour has been silent |

- **An hour shows one word:** the first that applies of `STALLED`, `quiet` and `slow`.
- **The warning says where the silence is.** When the file is fresh but its counts stand still, the worker is alive and the other side is silent: `the worker answers, the warehouse sends nothing` for a pull, `the worker answers, no run ends` for a replay. When the file itself is old, the line says `the worker does not answer`.
- **Silence is counted in the scheduler's own reads,** so it grows in steps of the interval: 30 s, 1 minute, and so on. `STALLED 2m 00s` means at least 2 minutes. A read that comes much later than planned means the laptop slept. It counts as one interval. So waking the laptop does not mark every hour as stalled.
- **A read counts as silent only when the worker had its chance to report.** That is: the worker has written its file again since the read before, with nothing new in it. Or it writes no more: its file is older than 5 of its writes (10 s). A read that finds the very same fresh file again says nothing about the hour.
- **Both steps are watched all the time,** whatever the heartbeat shows. A run has a time limit of 2 s (N6). Two minutes without a replayed run mean that the replay worker itself hangs.
- **The tool does not stop a stalled hour (D19).** The hour ends as it did before this change: the driver cancels the query after its timeout and the hour fails alone, or the engineer presses Ctrl-C. `-Preplay.resume=latest`, `-Preplay.rerun=<hour>` or a second `replaySync` pulls the hour again.
- **A side effect:** if row streaming does not work on the real warehouse ([5-data-handling-notes.md, section 5.2](5-data-handling-notes.md#52-jdbc-streaming-and-normal-fetch)), bytes arrive in one jump per query. The console then shows `quiet` on many lines, which is a hint to check it.

### Settings

Every limit is one setting, as everywhere else.

| Setting | Option | Default | Meaning |
|---|---|---|---|
| `replay.progress.intervalSeconds` | `-Preplay.progressSeconds` | 30 | The progress lines come this often. 0 prints only the lines for changes. The files are then still read every 30 s, to find a stalled hour |
| `replay.progress.workerIntervalMs` | none | 2000 | How often a worker writes its file |
| `replay.progress.stalledAfterSeconds` | `-Preplay.stalledAfterSeconds` | 120 | No new data for this long: the hour is stalled |
| `replay.progress.slowBelow` | none | 0.5 | Under this share of the usual speed, an hour is slow |

Refused at start-up: an interval below 0, a `workerIntervalMs` or a `stalledAfterSeconds` below 1, and a `slowBelow` outside 0 to 1. With a `slowBelow` of 0, no hour is called slow.

The interval of the lines should stay well above the interval of the workers. To try a line every second, also set `replay.progress.workerIntervalMs` to a few hundred milliseconds.

### How the constraints are kept

| Constraint | How |
|---|---|
| Whole lines (Gradle `JavaExec`) | Every update is a line through the logging helper. A bar is plain characters on such a line, and it is printed again at every interval. Nothing is drawn again in place, unless the session is started with the two flags of the live panel (section 7.12). Without them the output reads the same in a terminal, under Gradle and in a file |
| Counts only (S2) | The file has number fields, an hour key and fixed words. The console prints only what is built from them. The text of a worker never reaches the console: a failed hour names its step log, as before |
| No new query (N2) | Section 7.3 |
| Data stays local (S1) | The file is in the session folder, under the data root |
| Memory (N3) | A worker keeps a few counters. The scheduler keeps the last files of the hours in flight |
| Isolation (R12) | The scheduler only reads. A worker that cannot write its file goes on pulling |
| Cleanup (R15) | The file is deleted with its session |
| Speed (N1) | A counter per row, where a row is 54 KB on average. A file of about 200 bytes every 2 s per worker |

## 7.6 What the console shows

The lines that the tool printed before stay as they are. New are the lines `pulling`, `in flight`, `replaying` and `hour ... pulled`, the lines about a stalled hour, and `counting runs` in the pre-check.

The examples of this section were captured before the live panel was built. A session that pulls or replays now prints one more line, after its `store` line or its `sync` line: `live panel`, which says how to start the session with the panel (section 7.12). No other line changed: the runs were made again, and they print the same kinds of lines, and this one more.

Every example of this section is real output of the code. The runs used the stand-in warehouse with made-up data, with the source model in real time, on a machine with 4 cores. Only the paths are shortened, and `...` marks lines that are left out here. One example is made up, and it says so. In these captures the separator `·` came out as `?`, because the console was not UTF-8 (section 7.10). It is put back here.

### `replay` on a cold store

This is the run of section 7.1 again, after the change: the same 8 hours and the same options. One thing was added for the example of a stalled hour below: the stand-in held hour 2026112716 for 200 seconds after its first 10,000 runs.

```text
08:51:12 INFO    replay      session 20261203-085112-0390 · agent sample · 2026112712 to 2026112720 (8 hours)
08:51:14 INFO    pre-checks  zone UTC · data root /tmp/replay-data · wiring and rules OK
08:51:14 INFO    store       0 hours already local · 8 hours to pull (155,622 runs, about 8.0 GB) · 52 GB free · 4 queries · 2 replay workers
08:51:19 INFO    pulling     0 of 8 hours · 0 of 155,622 runs (0%) · 0.0 GB of rows · 0 MB/s · time left not known
08:51:19 INFO    in flight   2026112712 [....................]   0%
08:51:19 INFO    in flight   2026112713 [....................]   0%
08:51:19 INFO    in flight   2026112714 [....................]   0%
08:51:19 INFO    in flight   2026112715 [....................]   0%
08:51:49 INFO    pulling     0 of 8 hours · 0 of 155,622 runs (0%) · 1.7 GB of rows · 58 MB/s · time left not known
08:51:49 INFO    in flight   2026112712 [....................]   0%
08:51:49 INFO    in flight   2026112713 [....................]   0%
08:51:49 INFO    in flight   2026112714 [....................]   0%
08:51:49 INFO    in flight   2026112715 [....................]   0%
08:52:19 INFO    pulling     0 of 8 hours · 8,000 of 155,622 runs (5%) · 3.2 GB of rows · 220 runs/s · 52 MB/s · about 11 min left
08:52:19 INFO    in flight   2026112712 [###.................]  19%
08:52:19 INFO    in flight   2026112713 [###.................]  16%
08:52:19 INFO    in flight   2026112714 [##..................]  13%
08:52:19 INFO    in flight   2026112715 [##..................]  11%
08:52:49 INFO    pulling     0 of 8 hours · 16,000 of 155,622 runs (10%) · 4.5 GB of rows · 208 runs/s · 44 MB/s · about 11 min left
08:52:49 INFO    in flight   2026112712 [#######.............]  39%
08:52:49 INFO    in flight   2026112713 [######..............]  32%
08:52:49 INFO    in flight   2026112714 [#####...............]  26%
08:52:49 INFO    in flight   2026112715 [####................]  22%
...
08:54:19 INFO    pulling     0 of 8 hours · 40,000 of 155,622 runs (25%) · 9.1 GB of rows · 215 runs/s · 63 MB/s · about 9 min left
08:54:19 INFO    in flight   2026112712 [###################.]  97%
08:54:19 INFO    in flight   2026112713 [################....]  81%
08:54:19 INFO    in flight   2026112714 [#############.......]  66%
08:54:19 INFO    in flight   2026112715 [###########.........]  56%
08:54:36 INFO    hour 2026112712 pulled (1/8) · 10,254 runs · 2.33 GB of rows into 0.43 GB (5.5x) · 3m 19s
08:54:49 INFO    pulling     1 of 8 hours · 40,254 of 155,622 runs (25%) · 10.6 GB of rows · 214 runs/s · 49 MB/s · about 9 min left
08:54:49 INFO    in flight   2026112713 [################....]  81%
08:54:49 INFO    in flight   2026112714 [#############.......]  66%
08:54:49 INFO    in flight   2026112715 [###########.........]  56%
08:54:49 INFO    in flight   2026112716 [....................]   0%
08:55:10 INFO    hour 2026112713 pulled (2/8) · 12,231 runs · 2.79 GB of rows into 0.51 GB (5.5x) · 3m 54s
08:55:19 INFO    pulling     2 of 8 hours · 48,485 of 155,622 runs (31%) · 11.6 GB of rows · 214 runs/s · 36 MB/s · about 8 min left
08:55:19 INFO    in flight   2026112714 [################....]  80%
08:55:19 INFO    in flight   2026112715 [#############.......]  67%
08:55:19 INFO    in flight   2026112716 [#...................]   9%
08:55:19 INFO    in flight   2026112717 [....................]   0%
08:55:49 INFO    pulling     2 of 8 hours · 52,485 of 155,622 runs (33%) · 13.1 GB of rows · 214 runs/s · 52 MB/s · about 8 min left
08:55:49 INFO    in flight   2026112714 [##################..]  93%
08:55:49 INFO    in flight   2026112715 [###############.....]  79%
08:55:49 INFO    in flight   2026112716 [#...................]   9%
08:55:49 INFO    in flight   2026112717 [....................]   0%
08:55:53 INFO    hour 2026112714 pulled (3/8) · 14,928 runs · 3.39 GB of rows into 0.62 GB (5.5x) · 4m 36s
08:55:56 INFO    hour 2026112712 done (1/8) · 10,254 runs · match 95.95% · expected difference 1.67% · mismatch 1.56% · couldn't replay 0.82%
...
09:03:43 INFO    hour 2026112716 pulled (6/8) · 20,651 runs · 4.71 GB of rows into 0.86 GB (5.5x) · 9m 06s
09:03:49 INFO    pulling     6 of 8 hours · 149,561 of 155,622 runs (96%) · 34.4 GB of rows · 189 runs/s · 40 MB/s · about 1 min left
09:03:49 INFO    in flight   2026112718 [###################.]  95%
09:03:49 INFO    in flight   2026112719 [################....]  83%
09:03:50 INFO    hour 2026112718 pulled (7/8) · 27,166 runs · 6.17 GB of rows into 1.13 GB (5.5x) · 7m 55s
09:04:19 INFO    pulling     7 of 8 hours · 152,727 of 155,622 runs (98%) · 35.2 GB of rows · 166 runs/s · 27 MB/s · about 1 min left
09:04:19 INFO    in flight   2026112719 [#################...]  89%
09:04:34 INFO    hour 2026112719 pulled (8/8) · 28,895 runs · 6.56 GB of rows into 1.20 GB (5.5x) · 7m 58s
09:04:49 INFO    replaying   4 of 8 hours · 81,324 of 155,622 runs (52%) · 175 runs/s · about 7 min left
09:04:49 INFO    in flight   2026112716 [########............]  40%
09:04:49 INFO    in flight   2026112717 [##############......]  74%
09:05:19 INFO    replaying   4 of 8 hours · 90,037 of 155,622 runs (57%) · 237 runs/s · about 5 min left
09:05:19 INFO    in flight   2026112716 [############........]  62%
09:05:19 INFO    in flight   2026112717 [##################..]  92%
09:05:31 INFO    hour 2026112717 done (5/8) · 78,910 runs · match 96.01% · expected difference 1.56% · mismatch 1.65% · couldn't replay 0.78%
09:05:49 INFO    replaying   5 of 8 hours · 98,398 of 155,622 runs (63%) · 272 runs/s · about 4 min left
09:05:49 INFO    in flight   2026112716 [################....]  83%
09:05:49 INFO    in flight   2026112718 [#...................]   7%
...
09:09:49 INFO    replaying   7 of 8 hours · 154,965 of 155,622 runs (99%) · 209 runs/s · about 1 min left
09:09:49 INFO    in flight   2026112719 [###################.]  97%
09:09:53 INFO    hour 2026112719 done (8/8) · 155,622 runs · match 95.96% · expected difference 1.59% · mismatch 1.69% · couldn't replay 0.75%
09:09:54 INFO    result      155,622 recorded runs · Match 149,334 (95.96%) · Expected difference 2,482 (1.59%) · Mismatch 2,637 (1.69%) · Couldn't replay 1,169 (0.75%)
```

- **The first lines come after 5 seconds.** Before the change, the first line after the `store` line came after 4 minutes 23 seconds. Now a heartbeat comes every 30 seconds: the totals, and a line for every hour in flight.
- **The whole run printed 38 heartbeats and 8 `pulled` lines,** next to the lines it had before. The heartbeats had 158 lines in all: up to 5 each during the pull with its 4 queries, and 2 or 3 each during the replay with its 2 workers.
- **A `done` line comes when the replay of its hour ends.** It no longer waits for a free replay worker.
- **The share of an hour moves a batch at a time.** A batch has 2,000 runs here, and hour 2026112712 has 10,254. So its share goes 0%, 19%, 39%, and so on. The bytes and the `MB/s` move all the time.
- **A bar has 20 places** and is rounded down, like the number next to it. It is drawn with `#` and `.`, so it reads the same on a console that is not UTF-8.
- **The bars are printed again at every interval.** They are not redrawn in place. Gradle passes on whole lines from the tool, and it owns the last line of the terminal for its own status (D17).

### How to read a line

| On the line | Meaning |
|---|---|
| `pulling` | The totals of the pull. Printed while hours remain to pull |
| `2 of 8 hours` | Hours whose pack is complete and in the store, of the hours to pull |
| `48,485 of 155,622 runs (31%)` | Runs written to a pack, of the runs the pre-check counted. It moves a batch at a time |
| `11.6 GB of rows` | Payload bytes received so far, before compression. It is not the size on disk, which the `store` line estimates |
| `214 runs/s` | The speed of the last 2 minutes |
| `36 MB/s` | The bytes of the last 30 seconds. 0 means that no row arrived |
| `about 8 min left` | For the pull, at the speed of the last 2 minutes. The replay of the last hours comes after it |
| `in flight` | One line for every hour that is pulled right now |
| `2026112714 [################....]  80%` | The share of the runs of this hour that is in the pack: as a bar of 20 places, and as a number |
| `48% quiet 30 s` | One word after the share gives the state of the hour: `quiet 30 s`, `slow` or `STALLED 2m 00s` (section 7.5) |
| `[....................] starting` | The worker of the hour has started and has not begun its step yet. `finishing` means that the step writes its last files |
| `hour ... pulled (3/8)` | The pack of this hour is in the store: its runs, the bytes of its rows, its size on disk, and how long the pull took |
| `replaying` | The same totals for the replay, once no pull is left. Its `in flight` lines show the hours that are replayed right now |

### `replaySync`

A short pull under `replaySync`: 6 small hours (`-Preplay.mock.runsPerHour=3000 -Preplay.mock.payloadKb=20`) in batches of 500 runs. The stand-in held hour 2026112714 for 170 seconds after its first 1,000 runs. This is the whole output.

```text
09:14:13 INFO    sync        agent sample · 2026112712 to 2026112718 · 0 hours already local · 6 hours to pull (14,223 runs, about 0.7 GB) · 4 queries · batch 500
09:14:18 INFO    pulling     0 of 6 hours · 0 of 14,223 runs (0%) · 0.0 GB of rows · 0 MB/s · time left not known
09:14:18 INFO    in flight   2026112712 [....................]   0%
09:14:18 INFO    in flight   2026112713 [....................]   0%
09:14:18 INFO    in flight   2026112714 [....................]   0%
09:14:18 INFO    in flight   2026112715 [....................]   0%
09:14:48 INFO    pulling     0 of 6 hours · 2,000 of 14,223 runs (14%) · 0.2 GB of rows · 57 runs/s · 6 MB/s · about 4 min left
09:14:48 INFO    in flight   2026112712 [######..............]  34%
09:14:48 INFO    in flight   2026112713 [#####...............]  28%
09:14:48 INFO    in flight   2026112714 [####................]  23%
09:14:48 INFO    in flight   2026112715 [###.................]  19%
09:15:18 INFO    pulling     0 of 6 hours · 4,000 of 14,223 runs (28%) · 0.4 GB of rows · 63 runs/s · 6 MB/s · about 3 min left
09:15:18 INFO    in flight   2026112712 [#############.......]  68%
09:15:18 INFO    in flight   2026112713 [###########.........]  57%
09:15:18 INFO    in flight   2026112714 [#########...........]  46%
09:15:18 INFO    in flight   2026112715 [#######.............]  39%
09:15:20 INFO    hour 2026112712 pulled (1/6) · 1,465 runs · 0.13 GB of rows into 0.03 GB (4.6x) · 1m 05s
09:15:41 INFO    hour 2026112713 pulled (2/6) · 1,747 runs · 0.15 GB of rows into 0.03 GB (4.6x) · 1m 25s
09:15:48 INFO    pulling     2 of 6 hours · 6,712 of 14,223 runs (47%) · 0.6 GB of rows · 71 runs/s · 8 MB/s · about 2 min left
09:15:48 INFO    in flight   2026112714 [#########...........]  46% quiet 30 s
09:15:48 INFO    in flight   2026112715 [###############.....]  79%
09:15:48 INFO    in flight   2026112716 [###.................]  16%
09:15:48 INFO    in flight   2026112717 [....................]   0%
09:16:18 INFO    pulling     2 of 6 hours · 8,212 of 14,223 runs (57%) · 0.7 GB of rows · 66 runs/s · 5 MB/s · about 2 min left
09:16:18 INFO    in flight   2026112714 [#########...........]  46% quiet 1m 00s
09:16:18 INFO    in flight   2026112715 [###################.]  99%
09:16:18 INFO    in flight   2026112716 [######..............]  33%
09:16:18 INFO    in flight   2026112717 [##..................]  14%
09:16:23 INFO    hour 2026112715 pulled (3/6) · 2,525 runs · 0.21 GB of rows into 0.05 GB (4.5x) · 2m 07s
09:16:48 INFO    pulling     3 of 6 hours · 10,237 of 14,223 runs (71%) · 0.9 GB of rows · 69 runs/s · 6 MB/s · about 1 min left
09:16:48 INFO    in flight   2026112714 [#########...........]  46% quiet 1m 30s
09:16:48 INFO    in flight   2026112716 [#############.......]  67%
09:16:48 INFO    in flight   2026112717 [########............]  44%
09:17:18 WARNING hour 2026112714 pull STALLED · no new data for 2m 00s at 1,000 of 2,133 runs · the worker answers, the warehouse sends nothing · the tool keeps waiting
09:17:18 INFO    pulling     3 of 6 hours · 11,237 of 14,223 runs (79%) · 1.0 GB of rows · 60 runs/s · 3 MB/s · about 1 min left (1 hour stalled)
09:17:18 INFO    in flight   2026112714 [#########...........]  46% STALLED 2m 00s
09:17:18 INFO    in flight   2026112716 [################....]  84%
09:17:18 INFO    in flight   2026112717 [###########.........]  58%
09:17:23 INFO    hour 2026112716 pulled (4/6) · 2,950 runs · 0.26 GB of rows into 0.06 GB (4.6x) · 2m 01s
09:17:48 INFO    pulling     4 of 6 hours · 12,687 of 14,223 runs (89%) · 1.1 GB of rows · 50 runs/s · 4 MB/s · about 1 min left (1 hour stalled)
09:17:48 INFO    in flight   2026112714 [#########...........]  46% STALLED 2m 30s
09:17:48 INFO    in flight   2026112717 [#################...]  88%
09:17:54 INFO    hour 2026112717 pulled (5/6) · 3,403 runs · 0.29 GB of rows into 0.06 GB (4.6x) · 2m 12s
09:18:14 INFO    hour 2026112714 pulled (6/6) · 2,133 runs · 0.18 GB of rows into 0.04 GB (4.6x) · 3m 59s
09:18:14 INFO    synced      6 hours · 14,223 runs in 241.2 s (59 runs/s) · 1.22 GB of rows into 0.27 GB of packs (4.6x) · store 0.27 GB
```

- **The line `hour ... in the store` became the `pulled` line,** so that both commands say it in the same words.
- **The held hour has no `moves again` line in this run.** It moved again and was complete before the next read, so its `pulled` line says it. When a read falls in between, the line comes.

### A stalled hour

From the run on the cold store above. The stand-in sends no rows for hour 2026112716 from about 08:57:50 on.

```text
08:57:49 INFO    pulling     4 of 8 hours · 83,089 of 155,622 runs (53%) · 18.9 GB of rows · 214 runs/s · 62 MB/s · about 6 min left
08:57:49 INFO    in flight   2026112716 [#########...........]  48%
08:57:49 INFO    in flight   2026112717 [######..............]  33%
08:57:49 INFO    in flight   2026112718 [####................]  22%
08:57:49 INFO    in flight   2026112719 [##..................]  13%
08:57:59 INFO    hour 2026112714 done (3/8) · 37,413 runs · match 96.13% · expected difference 1.57% · mismatch 1.56% · couldn't replay 0.74%
08:58:19 INFO    pulling     4 of 8 hours · 87,089 of 155,622 runs (55%) · 20.2 GB of rows · 206 runs/s · 43 MB/s · about 6 min left
08:58:19 INFO    in flight   2026112716 [#########...........]  48% quiet 30 s
08:58:19 INFO    in flight   2026112717 [########............]  41%
08:58:19 INFO    in flight   2026112718 [#####...............]  29%
08:58:19 INFO    in flight   2026112719 [##..................]  13%
08:58:49 INFO    pulling     4 of 8 hours · 89,089 of 155,622 runs (57%) · 21.3 GB of rows · 205 runs/s · 37 MB/s · about 5 min left
08:58:49 INFO    in flight   2026112716 [#########...........]  48% quiet 1m 00s
08:58:49 INFO    in flight   2026112717 [########............]  41%
08:58:49 INFO    in flight   2026112718 [#####...............]  29%
08:58:49 INFO    in flight   2026112719 [####................]  20%
08:59:19 INFO    pulling     4 of 8 hours · 95,089 of 155,622 runs (61%) · 22.2 GB of rows · 186 runs/s · 32 MB/s · about 5 min left
08:59:19 INFO    in flight   2026112716 [#########...........]  48% quiet 1m 30s
08:59:19 INFO    in flight   2026112717 [##########..........]  50%
08:59:19 INFO    in flight   2026112718 [#######.............]  36%
08:59:19 INFO    in flight   2026112719 [#####...............]  27%
08:59:34 INFO    hour 2026112715 done (4/8) · 55,089 runs · match 96.08% · expected difference 1.54% · mismatch 1.60% · couldn't replay 0.77%
08:59:49 WARNING hour 2026112716 pull STALLED · no new data for 2m 00s at 10,000 of 20,651 runs · the worker answers, the warehouse sends nothing · the tool keeps waiting
08:59:49 INFO    pulling     4 of 8 hours · 101,089 of 155,622 runs (64%) · 23.2 GB of rows · 158 runs/s · 35 MB/s · about 5 min left (1 hour stalled)
08:59:49 INFO    in flight   2026112716 [#########...........]  48% STALLED 2m 00s
08:59:49 INFO    in flight   2026112717 [###########.........]  58%
08:59:49 INFO    in flight   2026112718 [########............]  44%
08:59:49 INFO    in flight   2026112719 [######..............]  34%
```

- **The hour first shows as `quiet`.** That is normal for up to 2 minutes.
- **At 2 minutes it gets one warning line.** The line says where the silence is, and that the tool keeps waiting.
- **Its bar stands still,** and the word after it counts the silence.
- **The other three hours go on.** The time left no longer counts the stalled hour, and says so.

When rows come again, one line says it, and the hour is normal again:

```text
09:00:49 INFO    pulling     4 of 8 hours · 113,089 of 155,622 runs (72%) · 25.8 GB of rows · 165 runs/s · 47 MB/s · about 3 min left (1 hour stalled)
09:00:49 INFO    in flight   2026112716 [#########...........]  48% STALLED 3m 00s
09:00:49 INFO    in flight   2026112717 [###############.....]  75%
09:00:49 INFO    in flight   2026112718 [###########.........]  58%
09:00:49 INFO    in flight   2026112719 [#########...........]  48%
09:01:19 INFO    hour 2026112716 pull moves again after 3m 00s without data
09:01:19 INFO    pulling     4 of 8 hours · 119,089 of 155,622 runs (76%) · 27.6 GB of rows · 197 runs/s · 62 MB/s · about 3 min left
09:01:19 INFO    in flight   2026112716 [###########.........]  58%
09:01:19 INFO    in flight   2026112717 [################....]  83%
09:01:19 INFO    in flight   2026112718 [#############.......]  66%
09:01:19 INFO    in flight   2026112719 [#########...........]  48%
```

If no rows come, the tool keeps waiting and keeps saying so. This example is made up. The other hours are pulled, and the session waits for this one hour only:

```text
09:08:19 INFO    pulling     7 of 8 hours · 144,971 of 155,622 runs (93%) · 33.1 GB of rows · 0 runs/s · 0 MB/s · time left not known (1 hour stalled)
09:08:19 INFO    in flight   2026112716 [#########...........]  48% STALLED 10m 30s
```

The hour then ends as it did before. When the driver cancels the query after its timeout of 10 minutes, the hour fails alone, with the line of a failed hour, and `-Preplay.rerun=2026112716` pulls it again. When the driver cannot cancel, these two lines keep coming, and the engineer ends the session with Ctrl-C.

### A warm store

Nothing is pulled, so the heartbeat is the replay from the start. This is a replay of the first 4 hours of the run above, from the store it left:

```text
09:10:10 INFO    replay      session 20261203-091010-c886 · agent sample · 2026112712 to 2026112716 (4 hours)
09:10:10 INFO    pre-checks  zone UTC · data root /tmp/replay-data · wiring and rules OK
09:10:10 INFO    store       4 hours already local · 0 hours to pull (0 runs, about 0.0 GB) · 46 GB free · 4 queries · 2 replay workers
09:10:15 INFO    replaying   0 of 4 hours · 145 of 55,089 runs (0%) · time left not known
09:10:15 INFO    in flight   2026112712 [....................]   0%
09:10:15 INFO    in flight   2026112713 [....................]   0%
09:10:45 INFO    replaying   0 of 4 hours · 7,393 of 55,089 runs (13%) · 211 runs/s · about 4 min left
09:10:45 INFO    in flight   2026112712 [########............]  40%
09:10:45 INFO    in flight   2026112713 [#####...............]  26%
09:11:15 INFO    replaying   0 of 4 hours · 15,752 of 55,089 runs (28%) · 242 runs/s · about 3 min left
09:11:15 INFO    in flight   2026112712 [################....]  81%
09:11:15 INFO    in flight   2026112713 [############........]  60%
09:11:26 INFO    hour 2026112712 done (1/4) · 10,254 runs · match 95.95% · expected difference 1.67% · mismatch 1.56% · couldn't replay 0.82%
09:11:45 INFO    replaying   1 of 4 hours · 24,493 of 55,089 runs (44%) · 258 runs/s · about 2 min left
09:11:45 INFO    in flight   2026112713 [###################.]  96%
09:11:45 INFO    in flight   2026112714 [###.................]  16%
09:11:46 INFO    hour 2026112713 done (2/4) · 22,485 runs · match 96.07% · expected difference 1.60% · mismatch 1.61% · couldn't replay 0.72%
09:12:15 INFO    replaying   2 of 4 hours · 32,101 of 55,089 runs (58%) · 257 runs/s · about 1 min left
09:12:15 INFO    in flight   2026112714 [#########...........]  45%
09:12:15 INFO    in flight   2026112715 [###.................]  15%
09:12:45 INFO    replaying   2 of 4 hours · 40,720 of 55,089 runs (73%) · 278 runs/s · about 1 min left
09:12:45 INFO    in flight   2026112714 [##############......]  74%
09:12:45 INFO    in flight   2026112715 [########............]  40%
09:13:11 INFO    hour 2026112714 done (3/4) · 37,413 runs · match 96.13% · expected difference 1.57% · mismatch 1.56% · couldn't replay 0.74%
09:13:15 INFO    replaying   3 of 4 hours · 48,560 of 55,089 runs (88%) · 274 runs/s · about 1 min left
09:13:15 INFO    in flight   2026112715 [############........]  63%
09:13:45 INFO    replaying   3 of 4 hours · 52,322 of 55,089 runs (94%) · 232 runs/s · about 1 min left
09:13:45 INFO    in flight   2026112715 [################....]  84%
09:14:08 INFO    hour 2026112715 done (4/4) · 55,089 runs · match 96.08% · expected difference 1.54% · mismatch 1.60% · couldn't replay 0.77%
09:14:09 INFO    result      55,089 recorded runs · Match 52,932 (96.08%) · Expected difference 851 (1.54%) · Mismatch 883 (1.60%) · Couldn't replay 423 (0.77%)
```

### The pre-check on a long window

The count before a first pull of 14 days, in a dry run with small hours (`-Preplay.mock.runsPerHour=600`). Before the change the console was silent until the `pre-checks` line, here for 88 seconds.

```text
09:18:43 INFO    replay      session 20261203-091843-1674 · agent sample · 2026111400 to 2026112800 (336 hours)
09:19:13 INFO    pre-checks  counting runs · 116 of 336 hours · 68,143 runs so far
09:19:43 INFO    pre-checks  counting runs · 232 of 336 hours · 137,368 runs so far
09:20:11 INFO    pre-checks  zone UTC · data root /tmp/replay-data · wiring and rules OK
09:20:11 INFO    store       0 hours already local · 336 hours to pull (201,507 runs, about 10.4 GB) · 46 GB free · 4 queries · 2 replay workers
09:20:11 INFO    dry run     nothing was pulled or replayed
```

## 7.7 The requirement

The requirement is **R16 Live progress**, in [0-requirements.md, section 2.1](0-requirements.md#21-functional). Its text was agreed with this design.

Where the other documents hold it:

| Document | Section | What is there |
|---|---|---|
| [1-user-journey.md](1-user-journey.md) | 1.4, step 1, and 1.5 | The lines in the journey, the live panel with its two flags, and the row "A pull sends nothing for 2 minutes" |
| [2-architecture.md](2-architecture.md) | 2.4, 2.5, 2.11, 2.15, 2.16 | The progress file and the file of the lines in the process model and in the layout, the five settings, the row for R16 |
| [3-decisions.md](3-decisions.md) | D16 to D20 | The decisions |
| [4-code-design.md](4-code-design.md) | 4.3, 4.4, 4.6, 4.8 | The package `replay.progress`, where to look when the panel is wrong, the classes on the path of a run, the knobs of the stand-in warehouse, the status |

## 7.8 Classes that changed

This is the list for the progress lines of sections 7.5 and 7.6. The live panel came after them, and section 7.12 has its own list. Three files that are named under "Not changed" here were changed for the panel: `ReplayCommand`, `ReplayLogger` and the Gradle script.

### New

| Class | Package | Its one job |
|---|---|---|
| `UnitProgress` | `replay.model` | What one worker reports: the fields of section 7.5, with their JSON codec. Pure data |
| `WorkerProgress` | `replay.progress` | In a worker: holds the counters, and writes the file every 2 s and at once when the phase changes |
| `ProgressReader` | `replay.progress` | In the scheduler: reads the file of one step of one hour. A file that cannot be read, or that another process wrote, counts as no file |
| `Stage` | `replay.progress` | The two stages that report progress, the pull and the replay: the step name of their worker and their words on the console |
| `ProgressView` | `replay.progress` | Pure: from what the scheduler read, and from what the reads before saw, to totals, speeds, the time left and the state of every hour. Its file also holds the data it takes and gives: `StageReading`, `StageHistory`, `StageView` |
| `ProgressLines` | `replay.progress` | Pure: from that view to the lines of section 7.6 |
| `ProgressReporter` | `replay.session` | The timer in the scheduler JVM: read, work out, print. It prints a warning when an hour stalls, and a line when it moves again |

`replay.progress` is a new package. In the list of [4-code-design.md, section 4.3](4-code-design.md#43-packages-of-the-framework) it stands after `replay.store` and before `replay.sync`, so that `sync`, `replayer` and `session` may use it. It uses only `model`, `config` and `store`.

### Changed

| Class | Change |
|---|---|
| `PackAssembler` | Counts every row and its bytes, and the runs of every complete batch, into `WorkerProgress` |
| `HourSync` | Sets the phase: `pulling` before the fetch, `finishing` after it |
| `HourReplay` | Reports the number of runs to replay, and every run it has replayed |
| `UnitWorkerCommand` | Starts `WorkerProgress` with the file of its step, where it starts `WorkerHeapSampler` |
| `DataLayout` | The path of the progress file of a step |
| `WorkerLauncher` | Can say which workers run right now: the step, the hour, the process id and the start time of each. It starts and ends workers as before |
| `Scheduler` | Starts the reporter with the runs to expect of every hour, and stops it when the session ends. Tells it when an hour is pulled, replayed or failed. `syncOnly` takes the expected runs. The hour lines go through the reporter. The `done` line is printed when the replay ends, and no longer as one more task on the replay queue |
| `ReplaySyncCommand` | Passes the counts of the plan to `syncOnly` |
| `Prechecks` | Prints a `counting runs` line when 30 seconds have passed since its last line |
| `ReplaySettings`, `ReplayOptions`, `reference.conf` | The four settings, the two options, the checks at start-up |
| `SyntheticRunSource`, `SourceModel` | The stand-in warehouse delivers rows as a real one does: nothing during the fixed cost of a query, then one run after the other over the rest of its time. Before, it made all rows of a batch at once and slept afterwards. And three new knobs hold one hour: it stops sending rows after a number of runs, for a number of seconds. Section 7.9 uses both |

### Not changed

- **The interface to the warehouse.** `RunSource` and `RowSink` stay as they are, so the organisation's own source needs no change. `WarehouseRunSource`, `WarehouseRepository` and `JdbcWarehouseRepository` keep their three statements (N2).
- **The files of a pack and of a report.** `PackWriter`, `PackManifest`, the report model and the HTML page.
- **The commands.** `ReplayCommand` is unchanged, and `ReplaySyncCommand` only passes one more value.
- **The logging helper and the Gradle script.** The lines go through `ReplayLogger` as before, and `gradle/replay-tasks.gradle.kts` passes the new options on like every other one.
- **The text of the `hour ... done` line, and the exit codes.**

## 7.9 How it is tested, and how to try it

### Specs

All of it runs on made-up data, with no warehouse (S5). The specs of the live panel are listed in section 7.12.

| What | How |
|---|---|
| The numbers | `ProgressViewSpec` is pure: what the scheduler read goes in, a view comes out. It covers the speed windows, the time left with and without a stalled hour, and every state of section 7.5 at its limits |
| The text | `ProgressLinesSpec` compares whole lines, in every form of section 7.6 |
| Counts only | `UnitProgress` has no text field except the hour key and the fixed words, and `UnitProgressSpec` asserts its whole JSON |
| The file | `WorkerProgressSpec` and `ProgressReaderSpec` write and read in a temporary folder: half a file, a file of another process, no file |
| Stalled | `ProgressReporterSpec` gives the times of its reads by hand: one warning when an hour stalls, one line when it moves again, no warning after a late read |
| The workers and the scheduler | The specs of `PackAssembler`, `HourSync`, `HourReplay`, `UnitWorkerCommand`, `WorkerLauncher`, `Scheduler` and `Prechecks` check what each of them reports, and when |
| The stand-in warehouse | `SourceModelSpec` and `SyntheticRunSourceSpec`: the runs of a batch arrive over its time, and the held hour is silent for the time that is set |
| End to end | `ReplaySyncCommandSpec` pulls two hours with real worker JVMs, a line every second and a stalled limit of 2 s. The stand-in holds one hour for 5 seconds. The log has the progress lines, one stalled warning and one `moves again` line, and both hours are in the store. `ReplayCommandSpec` checks the lines of a whole session: every hour is pulled first and replayed after that |

### Try it by hand

The commands need an agent, so run them on the branch `feature/sample-agent-adapter` with this change merged in. The stand-in warehouse is the default source, so nothing else is needed.

A pull as slow as the model of the warehouse, with the lines of section 7.6. Eight hours take about 17 minutes and about 7 GB under the data root:

```bash
./gradlew :sample-agent:replay -Preplay.agent=sample -Preplay.from=2026112712 -Preplay.to=2026112720 -Preplay.mock.sourceModel.timeScale=1
```

The same with one hour that sends nothing for 200 seconds after its first 10,000 runs. It shows `quiet`, then the warning, then `moves again`:

```bash
./gradlew :sample-agent:replay -Preplay.agent=sample -Preplay.from=2026112712 -Preplay.to=2026112720 -Preplay.mock.sourceModel.timeScale=1 -Preplay.mock.sourceModel.stallHour=2026112716 -Preplay.mock.sourceModel.stallAfterRuns=10000 -Preplay.mock.sourceModel.stallSeconds=200
```

A short try of about 4 minutes, with small hours and small batches. One hour is held for 170 seconds, so the warning comes too. This is the run under "`replaySync`" in section 7.6:

```bash
./gradlew :sample-agent:replaySync -Preplay.agent=sample -Preplay.from=2026112712 -Preplay.to=2026112718 -Preplay.mock.runsPerHour=3000 -Preplay.mock.payloadKb=20 -Preplay.batchSize=500 -Preplay.mock.sourceModel.timeScale=1 -Preplay.mock.sourceModel.stallHour=2026112714 -Preplay.mock.sourceModel.stallAfterRuns=1000 -Preplay.mock.sourceModel.stallSeconds=170
```

A second run of the same command finds the hours in the store and pulls nothing. To pull again, give every try a data root of its own with `-Preplay.dataRoot=<a folder outside the repository>`, or delete the packs with `replayClean`.

Every one of these sessions prints a `live panel` line. It says how to see the session on one screen: start the same command as `./gradlew -q --console=plain ...` (section 7.12).

| To see | Add |
|---|---|
| A line every 10 seconds | `-Preplay.progressSeconds=10` |
| Only the lines for changes | `-Preplay.progressSeconds=0` |
| A stalled hour sooner | `-Preplay.stalledAfterSeconds=60` |
| Every hour slow, as in office hours | `-Preplay.mock.sourceModel.drift=3` |
| The replay lines from the start | Run the first command a second time: the store is warm then |
| What a worker reports | `cat ~/replay-data/sessions/<session>/units/<hour>/sync-progress.json` while it runs |
| The whole session on one screen | Start the command as `./gradlew -q --console=plain ...` (section 7.12) |

## 7.10 Left out, and open questions

Left out on purpose:

- **No bar that is redrawn in place on the console of a session, and no colours.** Whole lines only (D17). The bars are drawn with plain characters, on lines that are printed again at every interval. The view that is drawn in place is the live panel, which a session shows only when it is started with two Gradle flags (D20, section 7.12).
- **No verdict shares in the heartbeat.** They stay on the `hour ... done` line.
- **No exact total per hour from the worker.** A pull uses the pre-check's count of its hour. The worker could report the size of its own run id list, but that needs a new method on `RowSink`, which the organisation's source uses. The two counts come from the same query, so it is not worth a change of that interface.
- **No time estimate before the pull starts.** The journey shows "about 6 h at 4 queries" in the plan line. It needs the speed of earlier pulls. The manifests hold it (`runs` and `syncMs`), so it is a small step after this one.
- **No chart of the pull speed in the report.** The scheduler could add its totals to `resources.csv` later (R13).
- **No stop and no retry of a stalled hour** (D19, options B and C). The tool reports the hour, and what ends it stays as it was.
- **`replayRun` and `replayProbe`.** They are short commands, and they stay as they are.
- **A percentage that moves inside a batch.** The share of an hour counts the runs in its pack, so it moves a batch at a time. An hour with fewer runs than one batch shows `0%` until it is pulled. The bytes and the `MB/s` on the totals line move all the time.
- **The CI design.** It is the next task. Two things carry over. These lines hold counts only, so they are safe in a CI log. And in the captured runs the separator `·` came out as `?`, because that console was not UTF-8. This is true for every line of the tool today, and a CI log can have the same problem.

Agreed in review:

- **The defaults of the display:** lines every 30 seconds, and stalled after 2 minutes. The first probe on the real warehouse should still check the 2 minutes: a good value is about three times the fixed cost of a query at 4 streams.
- **A stalled hour is only reported (D19).** This change adds the display. It does not stop a worker.
- **A line with a bar for every hour in flight (D17).** Decided after the first test of the code. The first design put all hours in flight on one line. That form is removed, and there is no setting for the style.

Open questions:

- **The 2 minutes on the real warehouse.** Nobody has measured the longest normal silence there. See the first point above.
- **Long sessions.** A first pull of 14 days takes about 6 hours, which is about 720 heartbeats of up to 5 lines at 30 seconds. Should the interval grow by itself after the first minutes, or is the setting enough? The design keeps one fixed interval, so that the engineer always knows when the next line is due.

## 7.11 Where the code differs from the first design

The first version of this design was written before the code. These points were decided while it was built:

| Point | First design | As built | Why |
|---|---|---|---|
| Who starts the reporter | `ReplayCommand` and `ReplaySyncCommand` | `Scheduler`, in `run` and in `syncOnly` | The scheduler knows the hours, their runs and the session, and it stops the reporter in every outcome. `ReplayCommand` did not have to change |
| How the reporter learns of a worker | `WorkerLauncher` tells it when a worker starts and ends | The reporter asks `WorkerLauncher` at every read which workers run | The launcher stays unaware of the reporter, and a worker that started and ended between two reads needs no state |
| The total of the runs | The pre-check's count | The pre-check's count for the hours that are not pulled yet, and the real count of the pulled ones | If a count and its pack ever differ, the line still ends at 100% |
| A long time left | `about 262 min left` | `about 4 h 22 min left` from one hour on | Easier to read on a first pull of 14 days |
| The `pulled` line of a small hour | Always in GB | In MB when the rows of the hour are under 0.1 GB | A try with small hours would read `0.00 GB` |
| The last write of a worker | Once more when the step ends | At once when the phase changes | The phase `finishing` is the last state, and the scheduler stops reading when the worker has ended |
| When a read counts as silent | Every read without new data | Only when the worker has written again since, or writes no more | With a short interval the scheduler can read the same file twice. That says nothing about the hour |
| The warning of a replay | One text | `the worker answers, no run ends` for a replay | "The warehouse sends nothing" would be wrong there |
| The knob that holds an hour | One knob | `replay.mock.sourceModel.stallHour`, `stallAfterRuns`, `stallSeconds` | Which hour, after how many runs, for how long |
| The totals of the replay | Not said | The scheduler reads the list of wanted runs (`runsOf`) to know the runs to replay of every hour. Without the list it uses the manifest of the pack, and for an hour that is not pulled yet the pre-check's count | A session that replays only the runs that were wrong must not show the whole hour as its total |
| The hours in flight | All on one line: `2026112714 80% · 2026112715 67%` | A line for every hour, with a bar of 20 places | Decided in review after the first test of the code: a column of bars is easier to scan than a row of numbers. The price is more lines: up to 5 every 30 seconds for a pull with 4 queries, where the first design had 2 |
| The end-to-end specs | Both commands hold an hour, stalled limit 1 s | `ReplaySyncCommandSpec` holds an hour, with a limit of 2 s. `ReplayCommandSpec` checks the lines without a held hour | Two reads have to see the silence, and one held hour of 5 seconds in the build is enough |

## 7.12 The live panel

This section is the design of a second view of the same progress: one screen that is drawn again in place, on the terminal of the session itself. It is built. The decision is [D20](3-decisions.md#d20-how-a-live-panel-reaches-the-screen). The end of this section says where the code differs from the first versions of this design.

The lines of section 7.6 are a log: they scroll, and the newest state is at the bottom, between older lines. The panel is the other view. It shows the whole session at one place on the screen, and it changes there.

The design in short:

- **The session draws the panel itself.** A session that is started with `./gradlew -q --console=plain` draws the panel on its own terminal every second, in place. There is nothing else to start.
- **The lines go to a file.** Every line of section 7.6 is written to `console.log` in the session folder. While the panel has the terminal, the lines are only there.
- **Without the two flags nothing changes.** The session prints its lines as before, and one new line says how to get the panel.
- **The constraints hold.** The panel holds counts only (S2), it is made from numbers the scheduler has anyway (N2), and every new part is Scala (C1).

### What it shows

Every screen of this section is real: it is what a session wrote to its terminal, on the stand-in warehouse. The sessions have the options of the runs in section 7.6, and `-q --console=plain`. They were run again for this section, so their times and their session ids are other ones. Only the paths are shortened.

`replay` over 8 hours, just after hour 2026112716 is reported as stalled. The panel is 110 columns wide:

```text
session 20261203-144316-9939 · 2026112712 to 2026112720 (8 hours)                            14:51:53 · 8m 35s
--------------------------------------------------------------------------------------------------------------
pulling     [############........]  64%   about 4 min left (1 hour stalled) · 165 runs/s · 36 MB/s
            4 of 8 hours · 101,089 of 155,622 runs (64%) · 23.4 GB of rows
in flight   2026112716 [#########...........]  48%   10,000 of 20,651 runs   STALLED 2m 00s
            2026112717 [###########.........]  58%   14,000 of 23,821 runs
            2026112718 [########............]  44%   12,000 of 27,166 runs
            2026112719 [######..............]  34%   10,000 of 28,895 runs

replaying   [#######.............]  35%   waiting for the pull
            4 of 8 hours · 55,089 of 155,622 runs (35%)

changes     14:51:53  hour 2026112716 pull STALLED · no new data for 2m 00s at 10,000 of 20,651 runs · the wor
            14:50:34  hour 2026112715 done (4/8) · 55,089 runs · match 96.08% · expected difference 1.54% · mi
            14:49:26  hour 2026112714 done (3/8) · 37,413 runs · match 96.13% · expected difference 1.57% · mi

hours       00     06     12     18
20261127                  ####!p pp
            # replayed   r replaying   = in the store   p pulling   . waiting   ! stalled   x failed
```

| Part | What is there |
|---|---|
| The first line | The session, its window, the time of this screen, and how long the session has pulled and replayed. The time of the pre-checks is not in it |
| `pulling`, `replaying` | Two lines for each stage. The first has a bar and the share of its runs, the time left and the speeds. The second has the counts: hours, runs and bytes. A stage that has ended shows `done` in place of the time left |
| `waiting for the pull` | On the `replaying` line, in place of the time left: every hour that is still to replay is not pulled yet. On this screen the four hours that are left are all in flight in the pull |
| `in flight` | A line for every hour whose worker runs right now, under its stage: the bar and the share of section 7.6, and the runs of the hour. Words at the end give the phase (`starting`, `finishing`) and the state (`quiet`, `slow`, `STALLED`) of the hour |
| `changes` | The last 3 lines that the console would have printed at once: an hour is pulled, done, failed or stalled, or it moves again. The newest is on top, with its time. A long line is cut at the width of the panel, and the whole line is in `console.log`. A failed hour has a shorter line here, so that its reason is not cut off |
| `hours` | The window as a map: a row for each day and a place for each hour, in four groups of 6 hours. A place outside the window is empty |

The same session 4 minutes later. The stalled hour moved again and is pulled. The last pull is in flight, next to two replays:

```text
session 20261203-144316-9939 · 2026112712 to 2026112720 (8 hours)                           14:55:53 · 12m 35s
--------------------------------------------------------------------------------------------------------------
pulling     [###################.]  96%   about 1 min left · 191 runs/s · 33 MB/s
            7 of 8 hours · 150,727 of 155,622 runs (96%) · 34.5 GB of rows
in flight   2026112719 [################....]  83%   24,000 of 28,895 runs

replaying   [#########...........]  46%   about 8 min left · 184 runs/s
            4 of 8 hours · 72,077 of 155,622 runs (46%)
in flight   2026112716 [#...................]   9%   1,913 of 20,651 runs
            2026112717 [############........]  63%   15,075 of 23,821 runs

changes     14:55:48  hour 2026112718 pulled (7/8) · 27,166 runs · 6.17 GB of rows into 1.13 GB (5.5x) · 7m 52
            14:55:41  hour 2026112716 pulled (6/8) · 20,651 runs · 4.71 GB of rows into 0.86 GB (5.5x) · 8m 58
            14:54:21  hour 2026112717 pulled (5/8) · 23,821 runs · 5.49 GB of rows into 1.00 GB (5.5x) · 7m 03

hours       00     06     12     18
20261127                  ####rr =p
            # replayed   r replaying   = in the store   p pulling   . waiting   ! stalled   x failed
```

On this screen the replay reads `about 8 min left`, and a little over 4 minutes were left. Its speed is measured anew since it worked again, 90 seconds before, and one of its two workers has just started. "What moves, and when" below has more on this.

- **Both stages are on the screen at once.** The lines show the stage the session waits for (D17), to keep the number of lines small. A screen that is drawn in place has room for both.
- **A stage that has nothing to do is left out.** `replaySync` has no `replaying` block. A `replay` on a warm store has no `pulling` block.
- **The map shows 14 days at most.** A longer window shows 14 days from the first day that is not finished, and the line above the map says which days these are.
- **The most important part is on top.** A terminal with too few lines shows the top of the panel. The map is last, because it is the part that grows with the window.
- **Plain characters only,** as in the lines of section 7.6. There are no colours.

`replaySync`, in the short pull of section 7.9, at the moment its held hour is reported as stalled. The map of a session that only pulls has fewer marks, and `#` means that the hour is in the store:

```text
session sync-20261203-143056-dd9b · 2026112712 to 2026112718 (6 hours)                       14:34:01 · 3m 05s
--------------------------------------------------------------------------------------------------------------
pulling     [###############.....]  79%   about 1 min left (1 hour stalled) · 53 runs/s · 3 MB/s
            3 of 6 hours · 11,237 of 14,223 runs (79%) · 1.0 GB of rows
in flight   2026112714 [#########...........]  46%   1,000 of 2,133 runs   STALLED 2m 00s
            2026112716 [################....]  84%   2,500 of 2,950 runs
            2026112717 [###########.........]  58%   2,000 of 3,403 runs

changes     14:34:01  hour 2026112714 pull STALLED · no new data for 2m 00s at 1,000 of 2,133 runs · the worke
            14:33:05  hour 2026112715 pulled (3/6) · 2,525 runs · 0.21 GB of rows into 0.05 GB (4.5x) · 2m 07s
            14:32:23  hour 2026112713 pulled (2/6) · 1,747 runs · 0.15 GB of rows into 0.03 GB (4.6x) · 1m 25s

hours       00     06     12     18
20261127                  ##!#pp
            # in the store   p pulling   . waiting   ! stalled   x failed
```

### From the command to the prompt

This is everything that the terminal shows, from the start of a session to its end.

**1. The first lines are printed as lines.** They come before the session has work to show:

```text
14:43:16 INFO    replay      session 20261203-144316-9939 · agent sample · 2026112712 to 2026112720 (8 hours)
14:43:18 INFO    pre-checks  zone UTC · data root /tmp/replay-data · wiring and rules OK
14:43:18 INFO    store       0 hours already local · 8 hours to pull (155,622 runs, about 8.0 GB) · 51 GB free · 4 queries · 2 replay workers
```

**2. The session empties the terminal and draws the panel.** From here on it draws the same screen again every second. Nothing scrolls, and no line is printed.

**3. The last screen stays, and the last lines come under it.** The last screen has one more line, `ended`. Then the terminal gets lines again. The first says where the lines of the session are, and the others are the result lines of the command. This is the end of the `replay` session above:

```text
session 20261203-144316-9939 · 2026112712 to 2026112720 (8 hours)                           15:00:06 · 16m 47s
--------------------------------------------------------------------------------------------------------------
pulling     [####################] 100%   done
            8 of 8 hours · 155,622 of 155,622 runs (100%) · 35.5 GB of rows

replaying   [####################] 100%   done
            8 of 8 hours · 155,622 of 155,622 runs (100%)

changes     15:00:06  hour 2026112719 done (8/8) · 155,622 runs · match 95.96% · expected difference 1.59% · m
            14:58:58  hour 2026112718 done (7/8) · 126,727 runs · match 95.99% · expected difference 1.56% · m
            14:57:29  hour 2026112716 done (6/8) · 99,561 runs · match 96.01% · expected difference 1.56% · mi

hours       00     06     12     18
20261127                  ###### ##
            # replayed   r replaying   = in the store   p pulling   . waiting   ! stalled   x failed

ended       15:00:06 · the session ran for 16m 47s
15:00:06 INFO    lines       the lines of this session are in /tmp/replay-data/sessions/20261203-144316-9939/console.log
15:00:06 INFO    result      155,622 recorded runs · Match 149,334 (95.96%) · Expected difference 2,482 (1.59%) · Mismatch 2,637 (1.69%) · Couldn't replay 1,169 (0.75%)
15:00:06 INFO    groups      9 reasons for runs that are not a Match
15:00:06 INFO    coverage    no verdict (the window is 0 full days, at least 3 are needed) · 75 of 78 lines reached · 3 gaps
15:00:06 INFO    peak        Process memory of all JVMs 2,456 MB · Heap of the scheduler 33 MB · Largest heap of a worker 282 MB · Disk under the data root 6,638 MB
15:00:06 INFO    time        1010.2 s wall · sync 2936.3 s · replay 886.3 s (summed over workers)
15:00:06 INFO    report      sample-agent/build/reports/replay/20261203-144316-9939/report.html
```

- **A terminal of 110 columns and 30 lines shows all of it.** The tallest screen of this session has 21 lines. The last screen has 17, and the lines under it take 11 more on a terminal of 110 columns, because the long ones are folded there. They are shown unfolded here. On a terminal with fewer lines, the last lines push the top of the last screen out of view.
- **What was on the terminal before** is gone from view when the panel starts. Whether it is still in the history of the terminal depends on the terminal program.

### How it works

```
 scheduler JVM                                                      the terminal of the session
 +--------------------------------------+
 | ProgressReporter   timer, 1 s        |
 |   ProgressReader   read files        |
 |   ProgressView     counts            |    the error stream,
 |   ProgressPanel    draw as text      | ---through Gradle------>  the panel, drawn in place
 |   PanelFrame       add the places    |
 |   PanelTerminal    write             |
 |                                      |                           data root
 | every line of the command            |
 |   SessionLog       write             | ----------------------->  sessions/<session>/console.log
 +--------------------------------------+
```

- **The scheduler draws.** The numbers, the speeds and the state of every hour live in the scheduler JVM. So the screen is made there, from the view that the lines are made from. The panel and the lines cannot differ.
- **A frame draws every line at its own place.** For every line the frame sets the cursor to the start of that line of the terminal, writes the text and clears the rest of the line. After the last line it clears what is below, and the cursor waits there. A frame has no line end, so nothing scrolls. It changes no mode of the terminal, so a session that is stopped leaves nothing to restore.
- **The frames and the lines share one stream.** The lines of the tool go to the error stream, and the frames go there too. So the first lines, the screens and the last lines reach the terminal in the order in which they were written. On two streams nothing keeps that order: the result lines could arrive before the last screen, and that screen would then clear them.
- **While the panel has the terminal, the console is silent.** The scheduler sets the console handler of the JVM to print nothing, and sets it back after the last screen. The lines are still made, and `SessionLog` writes each of them to the file.
- **The session knows the two flags from the Gradle task.** A command cannot see how Gradle was started, and it cannot see its terminal. So every replay task passes the console and the log level of Gradle on as two options, and a session draws the panel only when they are `plain` and `quiet`.
- **The first screen is drawn when the session starts,** before its first worker. The last one is drawn when the last hour has ended.
- **One more timer task, no new thread.** The reporter of section 7.5 gets a second task on its timer. It uses the reads, the counts and the lock that the progress lines use.
- **A screen that cannot be drawn never stops the session (R12).** The session then runs on without a new screen, and the terminal gets its lines back at the end.
- **A session without work has no panel.** When nothing is to pull and nothing to replay, the session ends at once and draws nothing. A dry run draws nothing either.

### What moves, and when

| On the panel | How often it changes |
|---|---|
| The time and the elapsed time | Every second |
| The bytes, the phase of an hour (`starting`, `finishing`), the map | Every second, when a worker has written its progress file. A worker writes it every 2 seconds |
| The runs, the shares and the bars | When a batch was written. A batch of 2,000 runs takes 17 to 35 seconds in the source model, so a bar of the pull moves in steps, as in the lines. The replay counts run by run |
| The speeds, the time left, and the words `quiet`, `slow` and `STALLED` | Every 30 seconds, with the progress lines. These need a longer look back, and the panel and the lines agree on them |
| The word `quiet` or `STALLED` of an hour that counts runs again | Gone with the next screen |
| `changes` | With the next screen after the line was written |

- **A bar of the pull does not move inside a batch.** The worker counts a run when its batch is in the pack (section 7.5). What moves all the time is the bytes.
- **An hour that moves again loses its word at once.** `quiet` and `STALLED` say that the hour counts nothing new. When its runs rise, the next screen shows the new count without the word. The line `moves again` still comes with the next read, up to 30 seconds later. Found in the first sessions with the panel on their own terminal: with a screen every second, a held hour that pulled again read `STALLED 2m 30s` for 23 seconds, next to a count that rose twice.
- **The word itself comes with a read.** An hour is called `quiet` or `STALLED` up to 30 seconds after it fell silent, as in the lines.
- **The time left of the replay is rough while hours are still pulled.** The replay rests when it has replayed every pulled hour. When it works again, its speed is measured anew (section 7.5): for up to a minute the line reads `time left not known`, and the first numbers after that are too long, until both replay workers are busy. Once no hour is left to pull, it is the number of the `replaying` line.

### The two flags, and a session without them

```bash
./gradlew -q --console=plain :<agent-module>:replay -Preplay.agent=<agent> -Preplay.days=14
```

- **Why `-q --console=plain`.** A screen that is drawn in place has no line ends. Gradle passes such output on at once only in its quiet mode with the plain console. Without `-q` it holds the output back until a line ends, and with its own console it draws its status over the panel. Both were tried with a `JavaExec` task.
- **Without the two flags the session prints its lines,** exactly as in section 7.6. One line says how to get the panel. It comes after the `store` line of a `replay`, and after the `sync` line of a `replaySync`. These are the first lines of a `replaySync` over 2 small hours:

```text
14:35:48 INFO    sync        agent sample · 2026112712 to 2026112714 · 0 hours already local · 2 hours to pull (3,212 runs, about 0.2 GB) · 4 queries · batch 500
14:35:48 INFO    live panel  start with ./gradlew -q --console=plain to see this session on one screen
14:35:54 INFO    pulling     0 of 2 hours · 0 of 3,212 runs (0%) · 0.0 GB of rows · 0 MB/s · time left not known
14:35:54 INFO    in flight   2026112712 [....................]   0%
14:35:54 INFO    in flight   2026112713 [....................]   0%
```

- **A CI log and an IDE run window are not terminals.** Start the session there without the two flags.
- **The session cannot tell a terminal from a file.** A session that is started with the two flags and whose output goes to a file or through a pipe writes its screens there, with their control characters. `-Preplay.progress.panelIntervalMs=0` turns the panel off for such a session. It then prints its lines, and no line about the panel.
- **A command that no Gradle task started draws no panel.** It has nothing that tells it how its output reaches a terminal.

### The file of the lines

Every session writes its lines to `sessions/<session>/console.log` under the data root, with the panel and without it.

- **It has every line of the command,** from the first, which is printed before the session has a folder, to the last result line. A line reads there as on the console: the time, the level, the text.
- **While the panel has the terminal, the lines are only there.** The session writes the progress lines every 30 seconds and the lines for changes at once, as it would print them. To follow them while the panel is up: `tail -f <data root>/sessions/<session>/console.log` in another terminal. Nothing needs it.
- **The path is printed** under the last screen, in the line `lines`. A `replaySync` writes its file to `sessions/sync-<id>/`.
- **A session that is resumed goes on in its file.**
- **No file** for a dry run, and for a `replaySync` that finds every hour in the store. They leave no session folder.
- **The line of an error that ends the command is not in the file.** It is printed when the command has ended, after the file is closed, so it is on the terminal only.
- **Counts only (S2).** The file gets what the console would get, and nothing else.

### A session that is stopped

Ctrl-C stops a session with the panel as it stops one without it. This is the terminal after Ctrl-C, 40 seconds into a `replay` over 6 small hours:

```text
session 20261203-143814-210e · 2026112712 to 2026112718 (6 hours)                              14:38:51 · 35 s
--------------------------------------------------------------------------------------------------------------
pulling     [##..................]  14%   about 3 min left · 65 runs/s · 7 MB/s
            0 of 6 hours · 2,000 of 14,223 runs (14%) · 0.2 GB of rows
in flight   2026112712 [######..............]  34%   500 of 1,465 runs
            2026112713 [#####...............]  28%   500 of 1,747 runs
            2026112714 [####................]  23%   500 of 2,133 runs
            2026112715 [###.................]  19%   500 of 2,525 runs

replaying   [....................]   0%   waiting for the pull
            0 of 6 hours · 0 of 14,223 runs (0%)

changes     none yet

hours       00     06     12     18
20261127                  pppp..
            # replayed   r replaying   = in the store   p pulling   . waiting   ! stalled   x failed
^C
$
```

- **The screen that was drawn last stays,** and the prompt comes under it. A frame leaves the cursor under the last line of the panel, so nothing is written over the screen.
- **There is no last screen and no line after it.** Gradle leaves the terminal when Ctrl-C is pressed, so a session that is stopped prints nothing more. This is the same without the panel.
- **Nothing is left to restore.** The panel changed no mode of the terminal.
- **`console.log` has the lines up to that moment.** The session id is in the first line of the screen, and `-Preplay.resume=<session>` goes on with the session.
- **Every worker is stopped, and none starts after the stop.** This was not so before the panel was tried with Ctrl-C. A `replaySync` that was stopped while 2 hours waited left the workers of these 2 hours behind. They pulled their hours to the end, for 1 minute and 42 seconds, and a start of the same command in that time was refused by the stand-in warehouse: it counted 6 queries, and its cap is 4. This is fixed with the panel ([4-code-design.md, section 4.11](4-code-design.md#411-defects-that-the-specs-found)). After the fix, two `replaySync` sessions and a `replay` were stopped one after the other, each while hours waited: a second later no worker ran, the staging folder of the session was gone, and the next session started at once and found the pulled hours in the store.

### An hour that fails

A `replay` over 4 small hours. Two of them cannot be put into the store: a file lies where the folder of their day should be. This is the screen just after the second of them failed:

```text
session 20261203-150014-e29d · 2026112722 to 2026112802 (4 hours)                            15:03:50 · 3m 35s
--------------------------------------------------------------------------------------------------------------
pulling     [#########...........]  47%   about 1 min left · 11 runs/s · 0 MB/s
            0 of 4 hours · 2 failed · 9,000 of 18,852 runs (47%) · 0.8 GB of rows
in flight   2026112722 [##################..]  91%   4,500 of 4,927 runs
            2026112723 [##################..]  94%   4,500 of 4,762 runs

replaying   [....................]   0%   waiting for the pull
            0 of 4 hours · 2 failed · 0 of 18,852 runs (0%)

changes     15:03:50  hour 2026112800 FAILED: the sync worker exited with code 12, see /tmp/replay-data/sessio
            15:03:34  hour 2026112801 FAILED: the sync worker exited with code 12, see /tmp/replay-data/sessio

hours       00     06     12     18
20261127                             pp
20261128    xx
            # replayed   r replaying   = in the store   p pulling   . waiting   ! stalled   x failed
```

- **A failed hour is an `x` in the map,** and the lines of both stages count it.
- **`changes` names the hour and the reason.** The reason ends with the path of the log of the worker, and the panel cuts that path off. The line that the console would print for the hour has its counts first and the reason at its end, where the panel would cut all of it off. That whole line is in `console.log`.
- **The session goes on (R12).** It pulls and replays the other hours, and the last screen shows both stages as `done` with the hours that failed. The result lines under it are those of a session without the panel.

### Settings

| Setting | Option | Default | Meaning |
|---|---|---|---|
| `replay.progress.panelIntervalMs` | none | 1000 | With `-q --console=plain`, the session draws the panel this often. 0 turns the panel off: the session prints its lines, and no line about the panel |

Refused at start-up: a value below 0.

### How the constraints are kept

| Constraint | How |
|---|---|
| Whole lines (Gradle `JavaExec`) | The lines stay the default: without the two flags every update is a whole line, and it reads the same in a terminal, under Gradle and in a file. The session draws in place only when the Gradle task says that Gradle passes such output on |
| Counts only (S2) | The panel is built from the view of section 7.5 and from lines of section 7.6. It holds counts, sizes, times, speeds, hour keys, the session id and fixed words. `console.log` holds the lines of the console and nothing else |
| No new query (N2) | The panel reads the progress files of the workers, and nothing else |
| Data stays local (S1) | `console.log` is in the session folder, under the data root |
| Isolation (R12) | A screen that cannot be drawn is skipped. A file of the lines that cannot be written is skipped too: the session runs on without it. Its lines are then on the console only, and under the panel they are lost |
| Cleanup (R15) | The file is deleted with its session |
| Language (C1) | Every part is a Scala class with a spec. The Gradle script only passes on how Gradle was started |
| Speed (N1) | Every second: one small file is read for every worker that runs, and about 2 KB are written to the terminal |

### Classes

New:

| Class | Package | Its one job |
|---|---|---|
| `ProgressPanel` | `replay.progress` | Pure: from the state of a session to the lines of the screen. Its file also holds the data it takes: `PanelState`, `PanelStage`, `PanelChange` |
| `PanelFrame` | `replay.progress` | Pure: from the lines of a screen to the characters that draw them in place |
| `PanelTerminal` | `replay.progress` | Writes a frame to the error stream, as it is |
| `SessionLog` | `replay.logging` | Keeps the lines of a command until its session has a folder, writes them and every later line to `console.log`, and takes the lines away from the console while the panel has the terminal |

Changed:

| Class | Change |
|---|---|
| `ProgressView` | A second, small step (`refresh`): the counts of a new read, with the speeds and the states of the last full read. An hour that counts runs again is no longer `quiet` or `STALLED` there. An hour in flight carries its runs. The speed of a stage is measured anew after a rest (section 7.5) |
| `ProgressLines` | The bar, the share, the time left, the counts and the speeds can be used one by one. Two new lines: `live panel` and `lines`. The lines of section 7.6 keep their text |
| `ProgressReporter` | The second timer task. It keeps the last views, the last 3 changes and the start of the session. With the two flags it takes the terminal, draws the first screen at the start and the last one at the end, and gives the terminal back. Without them it prints the `live panel` line. A line can have a shorter form for the panel |
| `Scheduler`, `ReplaySyncCommand` | Tell the reporter the whole window, also the hours that are in the store already. The map needs them. The scheduler gives the line of a failed hour its shorter form |
| `ReplayCommand`, `ReplaySyncCommand` | Start the file of the lines, give it the session, and close it. A session stores only the options that the engineer gave, without the two values of the Gradle tasks |
| `DataLayout` | The path of `console.log` |
| `ReplaySettings`, `reference.conf` | The setting |
| `ReplayOptions` | The two values that the Gradle tasks pass on: the console and the log level. From them: whether a screen can be drawn in place |
| `ReplayLogger` | The format of a line has a name, so that the file uses the format of the console |
| `ReplayModule` | Binds the clock, in the production zone. The reporter takes the time from it, so its spec can set it |
| `gradle/replay-tasks.gradle.kts` | Passes the two values on to every command |

Not changed: the workers and their progress files, the interface to the warehouse, and every line of section 7.6.

### How it is tested, and how to try it

| What | How |
|---|---|
| The screen | `ProgressPanelSpec` compares whole screens: both commands, a stage that has ended, a replay that waits for the pull, a stalled hour, a failed hour, a long window, a session that has ended |
| The characters | `PanelFrameSpec` compares the whole output for a screen. `PanelTerminalSpec`: a frame reaches the error stream as it is, and at once |
| The file of the lines | `SessionLogSpec` writes in a temporary folder: the lines from before the session had a folder, the format of a line, a session that is resumed, the console that is silent under the panel and gets its level back, a file that cannot be written |
| The numbers | `ProgressViewSpec`, for the step `refresh` between two reads, for an hour that counts runs again between them, and for the speed of a stage that works again after a rest |
| The reporter | `ProgressReporterSpec` gives the times by hand. With the two flags: the lines leave the terminal, it is emptied, the first screen is drawn, the counts move between two full reads, the last screen is drawn, the terminal is given back and the `lines` line is printed. Without them: the `live panel` line and no screen. No panel when it is turned off or when the session has no work |
| The order on one stream | `MainsSpec` starts `ReplaySyncMain` in a JVM of its own, as a quiet Gradle with the plain console would, and reads what it wrote: the first line, then the screens with no line end between them, then the `lines` line and the result line |
| End to end | `ReplaySyncCommandSpec` pulls two hours with real worker JVMs and the panel on the terminal: the terminal is emptied once, every screen is drawn in place, a screen says `STALLED`, the last one says `ended`, and `console.log` has every line. `ReplayCommandSpec` runs a session without the flags: it prints the `live panel` line, and `console.log` has its lines from the first to the last |

Tried by hand, with the sample agent on the stand-in warehouse. Every session ran on a pseudo terminal that recorded each character with its time. The screens of this section were put together again from these records, as a terminal of 110 columns and 30 lines shows them:

| Session | What was seen |
|---|---|
| `replay` over 8 hours at real size, one hour held for 200 seconds | The screens of this section. 1,013 screens in 16 minutes and 52 seconds, one a second, between the first lines and the result lines. `console.log` has the 173 lines that the session would have printed |
| `replay` over 6 small hours, one of them held | Both stages in 4 minutes, and a `console.log` from the first line to the `report` line |
| `replaySync` over the same hours | The pull alone, the held hour as `STALLED`, and the `synced` line under the last screen |
| `replay` again, on the store of the session before | The replay alone, 49 seconds |
| `replaySync` without the two flags | The lines, with the `live panel` line. Gradle draws its own status under them, as before |
| `replaySync` with the two flags and `panelIntervalMs=0` | The lines, and no `live panel` line |
| `replay`, stopped with Ctrl-C after 40 seconds | "A session that is stopped" above |
| Two `replaySync` sessions and a `replay`, each stopped with Ctrl-C while hours waited, and each started right after the one before | No worker runs a second after the stop, the staging folder is gone, and the next session finds the pulled hours in the store |
| `replay` with two hours that cannot be put into the store | "An hour that fails" above |

Not tried: a terminal program with a person in front of it, a terminal narrower than 110 columns, Windows, and the real warehouse.

To try it, start the short pull of section 7.9 with the two flags, in a terminal that is at least 110 columns wide and 30 lines high:

```bash
./gradlew -q --console=plain :sample-agent:replaySync -Preplay.agent=sample -Preplay.from=2026112712 -Preplay.to=2026112718 -Preplay.mock.runsPerHour=3000 -Preplay.mock.payloadKb=20 -Preplay.batchSize=500 -Preplay.mock.sourceModel.timeScale=1 -Preplay.mock.sourceModel.stallHour=2026112714 -Preplay.mock.sourceModel.stallAfterRuns=1000 -Preplay.mock.sourceModel.stallSeconds=170 -Preplay.dataRoot=/tmp/replay-panel-try
```

The same command with `replay` in place of `replaySync`, and with a new folder for `-Preplay.dataRoot`, shows both stages. Without `-q --console=plain` both print their lines.

### Where the code differs from the first versions of this section

**The panel was first built as a second command.** In the first build the session wrote its screen to a file, `panel.txt`, every 2 seconds, and a command `replayWatch` showed that file in a second terminal. It was taken out in review, before it was merged: a second command in a second terminal is more than an engineer should have to start to see a session. The screen and its numbers are the same. What changed:

| Point | The first build | Now | Why |
|---|---|---|---|
| Where the panel is drawn | In a second terminal, by `replayWatch` | On the terminal of the session, by the session | One command in one terminal |
| The lines while the panel is up | On the terminal of the session | In `console.log` | A terminal cannot scroll lines and hold a screen in place at once |
| The file `panel.txt` | Written every 2 seconds | Gone | Nothing reads it |
| How often a screen is drawn | Every 2 seconds, and the viewer read every second | Every second | The clock of the panel goes by the second |
| The stream of the frames | The output stream of the viewer | The error stream, with the lines | The order of lines and screens |
| A command that no Gradle task started | The viewer drew | No panel | A session cannot know its terminal, and a spec or a script that starts it must get lines |
| The word of an hour that counts runs again | `quiet` or `STALLED` until the next read, up to 30 seconds | Gone with the next screen | Found in the first sessions with a screen every second: a held hour read `STALLED 2m 30s` for 23 seconds, next to a count that rose twice |
| A failed hour of a `replay` in `changes` | The line of the console, cut at the width of the panel | A shorter line that begins with the hour and the reason | Found in a session with two failed hours: the reason stands at the end of the line of the console, and it was cut off |

These points were decided while the screen itself was built, and they still hold:

| Point | First version | As built | Why |
|---|---|---|---|
| A replay that waits for the pull | The time left and the speed, like every stage | `waiting for the pull` in their place, while every hour that is still to replay is not pulled yet | Found in the first run at real size. The replay had no hour to work on for 3 minutes, its speed of the last 2 minutes fell to 19 runs/s, and the panel read `about 1 h 28 min left`. The lines never showed this number, because they have the replay totals only when no pull is left |
| The speed of a stage after a rest | The speed of the last 2 minutes, whatever happened in them | Measured anew from the moment the stage works again (section 7.5). The `replaying` line gains from it too | Found in the second run at real size. The replay worked again after it had waited for 3 minutes, the wait was in its 2 minutes, and the panel read `about 4 h 04 min left` when 8 minutes were left |
| The share of an hour that starts or finishes | The word in place of the number, as in the lines | Always a number. The word stands at the end of the line | The columns of the panel stand still |
| The runs of the hours in flight | As long as their text | As wide as the longest of them | The words after them stand in a column |
| The first screen | With the first tick | At once when the session starts | The terminal is never empty |
| A session without work | Not said | No panel, and no line about it | It ends at once |
| What a session stores of its options | All of them | Without the two values of the Gradle tasks | They say how one command was started. A session that is resumed must not hand them on |
| The time | The system time | A clock that the module binds | The spec of the reporter sets the time by hand |

### Left out

- **No bar that moves inside a batch.** It needs the worker to count rows against a total that nobody knows (section 7.3).
- **No colours and no keys.** The panel only shows. It cannot scroll, sort, or stop an hour.
- **The pre-check is not on the panel.** The panel starts with the session, after the count. The `counting runs` line is printed before it.
- **The size of the terminal is not read.** Under Gradle the session has no terminal of its own to ask. The panel has a fixed width of 110 columns, and a line is cut there. A narrower terminal was not tried, and Windows was not tried.
- **No panel and lines at once on one terminal.** The lines are in the file.

# 7. Live progress for the pull

This document is the design of the live progress (R16). The design is built. Section 7.8 lists the classes, section 7.9 says how to try it, and section 7.11 says where the code differs from the first version of this design.

It answers one question: **what does the engineer see while data streams from the warehouse?** It covers the commands `replay` and `replaySync`.

Read [2-architecture.md, section 2.4](2-architecture.md#24-process-model) first for the process model: one scheduler JVM, and one worker JVM for each step of each hour.

The design in short:

- **Workers report counts.** Every worker writes a small file every 2 seconds: the rows, bytes and runs it has so far.
- **The scheduler prints them.** Every 30 seconds it reads these files and prints two lines: the totals of the pull, and the hours in flight. The first lines come after 5 seconds.
- **Silence gets a name.** An hour with no new data for 2 minutes is reported as `STALLED`, with the time it has been silent. The tool reports it and does not stop it.
- **The constraints hold.** Whole lines only, counts only (S2), and no new warehouse query (N2).
- **The size of the change:** 7 new source files, 13 changed classes, 5 settings, one new requirement (R16). The interface to the warehouse does not change.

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
| Is it working at all? | Two lines at least every 30 seconds. `MB/s` counts the bytes of the last 30 seconds, and bytes arrive row by row |
| How far is it? | Hours pulled of hours to pull. Runs pulled of the runs the pre-check counted, with a percentage. Bytes received |
| How fast is it, and how long will it take? | Runs per second, MB per second, and an estimate of the time left |
| Which hours are in flight? | Each hour that is being pulled, with its own percentage |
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

The four decisions of this design are in [3-decisions.md](3-decisions.md), each with the options that were considered and their pros and cons.

| Decision | Question | Choice |
|---|---|---|
| [D16](3-decisions.md#d16-how-the-progress-of-a-worker-reaches-the-console) | How does the progress of a worker reach the console? | The worker writes a small progress file, and the scheduler reads it on a timer |
| [D17](3-decisions.md#d17-what-the-console-prints-and-when) | What does the console print, and when? | Two lines on a timer (the totals, and the hours in flight), and a line at once when something changes. Every 30 seconds, the first lines after 5 seconds. As a choice, the hours in flight get a line with a bar each |
| [D18](3-decisions.md#d18-how-slow-and-stalled-are-told-apart) | How are slow and stalled told apart? | Fixed limits, one setting each. Stalled: no new data for 2 minutes. Slow: under half the speed of the other hours |
| [D19](3-decisions.md#d19-what-the-tool-does-about-a-stalled-hour) | What does the tool do about a stalled hour? | It only reports it. What ends a stalled hour stays as it was |

## 7.5 The design

### The path of a number

```
 sync worker JVM (one per hour)                       scheduler JVM                             console
 +--------------------------------+                   +-----------------------------------+
 | RunSource -> PackAssembler     |                   | ProgressReporter   timer, 30 s    |
 |   counts every row and batch   |                   |   ProgressReader   read the files |
 |            |                   |   units/<hour>/   |   ProgressView     speed, time    |     pulling    2 of 8 hours ...
 |            v                   | sync-progress.json|                    left, states   | --> in flight  2026112714 80% ...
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
| An hour in flight | Its key and the share of its runs that is done: `runsDone` of the pre-check's count for a pull, of `runsTotal` for a replay. Shares are rounded down, so an hour never shows 100% before it is done. Instead of the share it shows `starting` while the worker has not reported yet, and `finishing` in that phase |

- **The speed is measured in bytes and shown in runs.** Runs are written a batch at a time. A speed that counts written runs is 0 for half a minute and then jumps, and in the first minutes it is far too low. Bytes do not have that problem.
- **Time left is an estimate.** It assumes the speed of the last 2 minutes. The last hours of a window run with fewer than 4 streams, so the end can differ.
- **A stalled hour is left out of the time left,** and the line says so: `about 4 min left (1 hour stalled)`. When only stalled hours remain, it says `time left not known (1 hour stalled)`.
- **The replay has the same numbers, without bytes.** Its speed is the runs replayed in the last 2 minutes, per second. Hours that a resumed session finds finished count as replayed from the start.
- **One printer.** The reporter prints every progress line and every hour line, one after the other. So the two lines of a heartbeat always stay together.

### Slow and stalled

"Data" means: a row received, a batch written or a step to the next phase for a pull, and a run replayed for a replay. The scheduler compares the file of each hour with the one it read 30 seconds before.

| State | Rule | Shown as | What the tool does |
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
| `replay.progress.style` | `-Preplay.progressStyle` | `lines` | How the hours in flight are printed. `lines` puts all of them on one line. `bars` gives every hour a line of its own with a bar (section 7.6) |

Refused at start-up: an interval below 0, a `workerIntervalMs` or a `stalledAfterSeconds` below 1, a `slowBelow` outside 0 to 1, and a style that is not `lines` or `bars`. With a `slowBelow` of 0, no hour is called slow.

The interval of the lines should stay well above the interval of the workers. To try a line every second, also set `replay.progress.workerIntervalMs` to a few hundred milliseconds.

### How the constraints are kept

| Constraint | How |
|---|---|
| Whole lines (Gradle `JavaExec`) | Every update is a line through the logging helper. Nothing is drawn again in place. The output reads the same in a terminal, under Gradle and in a file |
| Counts only (S2) | The file has number fields, an hour key and fixed words. The console prints only what is built from them. The text of a worker never reaches the console: a failed hour names its step log, as before |
| No new query (N2) | Section 7.3 |
| Data stays local (S1) | The file is in the session folder, under the data root |
| Memory (N3) | A worker keeps a few counters. The scheduler keeps the last files of the hours in flight |
| Isolation (R12) | The scheduler only reads. A worker that cannot write its file goes on pulling |
| Cleanup (R15) | The file is deleted with its session |
| Speed (N1) | A counter per row, where a row is 54 KB on average. A file of about 200 bytes every 2 s per worker |

## 7.6 What the console shows

The lines that the tool printed before stay as they are. New are the lines `pulling`, `in flight`, `replaying` and `hour ... pulled`, the lines about a stalled hour, and `counting runs` in the pre-check.

Every example of this section is real output of the code. The runs used the stand-in warehouse with made-up data, with the source model in real time, on a machine with 4 cores. Only the paths are shortened, and `...` marks lines that are left out here. One example is made up, and it says so. In these captures the separator `·` came out as `?`, because the console was not UTF-8 (section 7.10). It is put back here.

### `replay` on a cold store

This is the run of section 7.1 again, after the change: the same 8 hours and the same options. One thing was added for the example of a stalled hour below: the stand-in held hour 2026112716 for 200 seconds after its first 10,000 runs.

```text
19:05:30 INFO    replay      session 20261202-190530-bd09 · agent sample · 2026112712 to 2026112720 (8 hours)
19:05:33 INFO    pre-checks  zone UTC · data root /tmp/replay-data · wiring and rules OK
19:05:33 INFO    store       0 hours already local · 8 hours to pull (155,622 runs, about 8.0 GB) · 53 GB free · 4 queries · 2 replay workers
19:05:38 INFO    pulling     0 of 8 hours · 0 of 155,622 runs (0%) · 0.0 GB of rows · 0 MB/s · time left not known
19:05:38 INFO    in flight   2026112712 0% · 2026112713 0% · 2026112714 0% · 2026112715 0%
19:06:08 INFO    pulling     0 of 8 hours · 0 of 155,622 runs (0%) · 1.7 GB of rows · 59 MB/s · time left not known
19:06:08 INFO    in flight   2026112712 0% · 2026112713 0% · 2026112714 0% · 2026112715 0%
19:06:38 INFO    pulling     0 of 8 hours · 8,000 of 155,622 runs (5%) · 3.3 GB of rows · 221 runs/s · 52 MB/s · about 11 min left
19:06:38 INFO    in flight   2026112712 19% · 2026112713 16% · 2026112714 13% · 2026112715 11%
19:07:08 INFO    pulling     0 of 8 hours · 16,000 of 155,622 runs (10%) · 4.2 GB of rows · 194 runs/s · 33 MB/s · about 12 min left
19:07:08 INFO    in flight   2026112712 39% · 2026112713 32% · 2026112714 26% · 2026112715 22%
19:07:38 INFO    pulling     0 of 8 hours · 24,000 of 155,622 runs (15%) · 5.6 GB of rows · 195 runs/s · 46 MB/s · about 11 min left
19:07:38 INFO    in flight   2026112712 58% · 2026112713 49% · 2026112714 40% · 2026112715 33%
19:08:08 INFO    pulling     0 of 8 hours · 32,000 of 155,622 runs (20%) · 7.3 GB of rows · 204 runs/s · 58 MB/s · about 10 min left
19:08:08 INFO    in flight   2026112712 78% · 2026112713 65% · 2026112714 53% · 2026112715 45%
19:08:38 INFO    pulling     0 of 8 hours · 40,000 of 155,622 runs (25%) · 9.1 GB of rows · 214 runs/s · 63 MB/s · about 9 min left
19:08:38 INFO    in flight   2026112712 97% · 2026112713 81% · 2026112714 66% · 2026112715 56%
19:08:53 INFO    hour 2026112712 pulled (1/8) · 10,254 runs · 2.33 GB of rows into 0.43 GB (5.5x) · 3m 18s
19:09:08 INFO    pulling     1 of 8 hours · 40,254 of 155,622 runs (25%) · 10.6 GB of rows · 214 runs/s · 49 MB/s · about 9 min left
19:09:08 INFO    in flight   2026112713 81% · 2026112714 66% · 2026112715 56% · 2026112716 0%
19:09:28 INFO    hour 2026112713 pulled (2/8) · 12,231 runs · 2.79 GB of rows into 0.51 GB (5.5x) · 3m 54s
19:09:38 INFO    pulling     2 of 8 hours · 48,485 of 155,622 runs (31%) · 11.7 GB of rows · 223 runs/s · 38 MB/s · about 8 min left
19:09:38 INFO    in flight   2026112714 80% · 2026112715 67% · 2026112716 9% · 2026112717 0%
19:10:08 INFO    pulling     2 of 8 hours · 52,485 of 155,622 runs (33%) · 13.1 GB of rows · 214 runs/s · 50 MB/s · about 8 min left
19:10:08 INFO    in flight   2026112714 93% · 2026112715 79% · 2026112716 9% · 2026112717 0%
19:10:11 INFO    hour 2026112714 pulled (3/8) · 14,928 runs · 3.39 GB of rows into 0.62 GB (5.5x) · 4m 36s
19:10:17 INFO    hour 2026112712 done (1/8) · 10,254 runs · match 95.95% · expected difference 1.67% · mismatch 1.56% · couldn't replay 0.82%
...
19:18:01 INFO    hour 2026112716 pulled (6/8) · 20,651 runs · 4.71 GB of rows into 0.86 GB (5.5x) · 9m 06s
19:18:06 INFO    hour 2026112718 pulled (7/8) · 27,166 runs · 6.17 GB of rows into 1.13 GB (5.5x) · 7m 53s
19:18:08 INFO    pulling     7 of 8 hours · 150,727 of 155,622 runs (96%) · 34.6 GB of rows · 191 runs/s · 40 MB/s · about 1 min left
19:18:08 INFO    in flight   2026112719 83%
19:18:38 INFO    pulling     7 of 8 hours · 154,727 of 155,622 runs (99%) · 35.3 GB of rows · 175 runs/s · 25 MB/s · about 1 min left
19:18:38 INFO    in flight   2026112719 96%
19:18:47 INFO    hour 2026112719 pulled (8/8) · 28,895 runs · 6.56 GB of rows into 1.20 GB (5.5x) · 7m 54s
19:19:08 INFO    replaying   4 of 8 hours · 87,375 of 155,622 runs (56%) · 215 runs/s · about 5 min left
19:19:08 INFO    in flight   2026112716 48% · 2026112717 93%
19:19:18 INFO    hour 2026112717 done (5/8) · 78,910 runs · match 96.01% · expected difference 1.56% · mismatch 1.65% · couldn't replay 0.78%
19:19:38 INFO    replaying   5 of 8 hours · 97,098 of 155,622 runs (62%) · 281 runs/s · about 3 min left
19:19:38 INFO    in flight   2026112716 74% · 2026112718 10%
...
19:23:08 INFO    replaying   7 of 8 hours · 154,317 of 155,622 runs (99%) · 243 runs/s · about 1 min left
19:23:08 INFO    in flight   2026112719 95%
19:23:17 INFO    hour 2026112719 done (8/8) · 155,622 runs · match 95.96% · expected difference 1.59% · mismatch 1.69% · couldn't replay 0.75%
19:23:17 INFO    result      155,622 recorded runs · Match 149,334 (95.96%) · Expected difference 2,482 (1.59%) · Mismatch 2,637 (1.69%) · Couldn't replay 1,169 (0.75%)
```

- **The first lines come after 5 seconds.** Before the change, the first line after the `store` line came after 4 minutes 23 seconds. Now two lines come every 30 seconds.
- **The whole run printed 36 such pairs and 8 `pulled` lines,** next to the lines it had before.
- **A `done` line comes when the replay of its hour ends.** It no longer waits for a free replay worker.
- **The share of an hour moves a batch at a time.** A batch has 2,000 runs here, and hour 2026112712 has 10,254. So its share goes 0%, 19%, 39%, and so on. The bytes and the `MB/s` move all the time.

### How to read a line

| On the line | Meaning |
|---|---|
| `pulling` | The totals of the pull. Printed while hours remain to pull |
| `2 of 8 hours` | Hours whose pack is complete and in the store, of the hours to pull |
| `48,485 of 155,622 runs (31%)` | Runs written to a pack, of the runs the pre-check counted. It moves a batch at a time |
| `11.7 GB of rows` | Payload bytes received so far, before compression. It is not the size on disk, which the `store` line estimates |
| `223 runs/s` | The speed of the last 2 minutes |
| `38 MB/s` | The bytes of the last 30 seconds. 0 means that no row arrived |
| `about 8 min left` | For the pull, at the speed of the last 2 minutes. The replay of the last hours comes after it |
| `in flight` | The hours that are pulled right now, each with the share of its runs that is in the pack |
| `2026112716 48% quiet 30 s` | One word after the share gives the state of the hour: `quiet 30 s`, `slow` or `STALLED 2m 00s` (section 7.5) |
| `2026112714 starting` | The worker of the hour has started and has not begun its step yet. `finishing` means that the step writes its last files |
| `hour ... pulled (3/8)` | The pack of this hour is in the store: its runs, the bytes of its rows, its size on disk, and how long the pull took |
| `replaying` | The same totals for the replay, once no pull is left. Its `in flight` line shows the hours that are replayed right now |
| `2026112714 [#########...........]  46%` | With the style `bars`: the same share as a bar of 20 places, one line for each hour |

### `replaySync`

A short pull under `replaySync`: 6 small hours (`-Preplay.mock.runsPerHour=3000 -Preplay.mock.payloadKb=20`) in batches of 500 runs. The stand-in held hour 2026112714 for 170 seconds after its first 1,000 runs. This is the whole output.

```text
19:01:01 INFO    sync        agent sample · 2026112712 to 2026112718 · 0 hours already local · 6 hours to pull (14,223 runs, about 0.7 GB) · 4 queries · batch 500
19:01:06 INFO    pulling     0 of 6 hours · 0 of 14,223 runs (0%) · 0.0 GB of rows · 0 MB/s · time left not known
19:01:06 INFO    in flight   2026112712 0% · 2026112713 0% · 2026112714 0% · 2026112715 0%
19:01:36 INFO    pulling     0 of 6 hours · 2,000 of 14,223 runs (14%) · 0.2 GB of rows · 65 runs/s · 7 MB/s · about 3 min left
19:01:36 INFO    in flight   2026112712 34% · 2026112713 28% · 2026112714 23% · 2026112715 19%
19:02:06 INFO    pulling     0 of 6 hours · 4,000 of 14,223 runs (28%) · 0.4 GB of rows · 67 runs/s · 6 MB/s · about 3 min left
19:02:06 INFO    in flight   2026112712 68% · 2026112713 57% · 2026112714 46% · 2026112715 39%
19:02:08 INFO    hour 2026112712 pulled (1/6) · 1,465 runs · 0.13 GB of rows into 0.03 GB (4.6x) · 1m 05s
19:02:28 INFO    hour 2026112713 pulled (2/6) · 1,747 runs · 0.15 GB of rows into 0.03 GB (4.6x) · 1m 26s
19:02:36 INFO    pulling     2 of 6 hours · 6,712 of 14,223 runs (47%) · 0.6 GB of rows · 71 runs/s · 7 MB/s · about 2 min left
19:02:36 INFO    in flight   2026112714 46% quiet 30 s · 2026112715 79% · 2026112716 16% · 2026112717 0%
19:03:06 INFO    pulling     2 of 6 hours · 8,212 of 14,223 runs (57%) · 0.7 GB of rows · 66 runs/s · 5 MB/s · about 2 min left
19:03:06 INFO    in flight   2026112714 46% quiet 1m 00s · 2026112715 99% · 2026112716 33% · 2026112717 14%
19:03:10 INFO    hour 2026112715 pulled (3/6) · 2,525 runs · 0.21 GB of rows into 0.05 GB (4.5x) · 2m 07s
19:03:36 INFO    pulling     3 of 6 hours · 10,237 of 14,223 runs (71%) · 0.9 GB of rows · 67 runs/s · 6 MB/s · about 1 min left
19:03:36 INFO    in flight   2026112714 46% quiet 1m 30s · 2026112716 67% · 2026112717 44%
19:04:06 WARNING hour 2026112714 pull STALLED · no new data for 2m 00s at 1,000 of 2,133 runs · the worker answers, the warehouse sends nothing · the tool keeps waiting
19:04:06 INFO    pulling     3 of 6 hours · 11,237 of 14,223 runs (79%) · 1.0 GB of rows · 58 runs/s · 3 MB/s · about 1 min left (1 hour stalled)
19:04:06 INFO    in flight   2026112714 46% STALLED 2m 00s · 2026112716 84% · 2026112717 58%
19:04:10 INFO    hour 2026112716 pulled (4/6) · 2,950 runs · 0.26 GB of rows into 0.06 GB (4.6x) · 2m 01s
19:04:36 INFO    pulling     4 of 6 hours · 12,687 of 14,223 runs (89%) · 1.1 GB of rows · 50 runs/s · 4 MB/s · about 1 min left (1 hour stalled)
19:04:36 INFO    in flight   2026112714 46% STALLED 2m 30s · 2026112717 88%
19:04:42 INFO    hour 2026112717 pulled (5/6) · 3,403 runs · 0.29 GB of rows into 0.06 GB (4.6x) · 2m 12s
19:05:01 INFO    hour 2026112714 pulled (6/6) · 2,133 runs · 0.18 GB of rows into 0.04 GB (4.6x) · 3m 59s
19:05:01 INFO    synced      6 hours · 14,223 runs in 240.7 s (59 runs/s) · 1.22 GB of rows into 0.27 GB of packs (4.6x) · store 0.27 GB
```

- **The line `hour ... in the store` became the `pulled` line,** so that both commands say it in the same words.
- **The held hour has no `moves again` line here.** It moved again and was complete before the next read, so its `pulled` line says it.

### Bars for the hours in flight

With `-Preplay.progressStyle=bars`, every hour in flight gets a line of its own with a bar, in place of the one `in flight` line. Everything else stays the same: the totals line, the `pulled` and `done` lines, and the warning.

This is the short run of the `replaySync` example above, as a `replay` with bars: 6 small hours in batches of 500 runs, and hour 2026112714 held for 170 seconds.

```text
08:23:47 INFO    pulling     0 of 6 hours · 0 of 14,223 runs (0%) · 0.0 GB of rows · 0 MB/s · time left not known
08:23:47 INFO    in flight   2026112712 [....................]   0%
08:23:47 INFO    in flight   2026112713 [....................]   0%
08:23:47 INFO    in flight   2026112714 [....................]   0%
08:23:47 INFO    in flight   2026112715 [....................]   0%
08:24:17 INFO    pulling     0 of 6 hours · 2,000 of 14,223 runs (14%) · 0.2 GB of rows · 66 runs/s · 7 MB/s · about 3 min left
08:24:17 INFO    in flight   2026112712 [######..............]  34%
08:24:17 INFO    in flight   2026112713 [#####...............]  28%
08:24:17 INFO    in flight   2026112714 [####................]  23%
08:24:17 INFO    in flight   2026112715 [###.................]  19%
...
08:25:17 INFO    pulling     2 of 6 hours · 6,712 of 14,223 runs (47%) · 0.6 GB of rows · 71 runs/s · 5 MB/s · about 2 min left
08:25:17 INFO    in flight   2026112714 [#########...........]  46% quiet 30 s
08:25:17 INFO    in flight   2026112715 [###############.....]  79%
08:25:17 INFO    in flight   2026112716 [###.................]  16%
08:25:17 INFO    in flight   2026112717 [....................]   0%
08:25:22 INFO    hour 2026112713 done (2/6) · 3,212 runs · match 96.01% · expected difference 1.53% · mismatch 1.65% · couldn't replay 0.81%
08:25:47 INFO    pulling     2 of 6 hours · 8,212 of 14,223 runs (57%) · 0.7 GB of rows · 66 runs/s · 5 MB/s · about 2 min left
08:25:47 INFO    in flight   2026112714 [#########...........]  46% quiet 1m 00s
08:25:47 INFO    in flight   2026112715 [###################.]  99%
08:25:47 INFO    in flight   2026112716 [######..............]  33%
08:25:47 INFO    in flight   2026112717 [##..................]  14%
08:25:51 INFO    hour 2026112715 pulled (3/6) · 2,525 runs · 0.21 GB of rows into 0.05 GB (4.5x) · 2m 07s
08:26:06 INFO    hour 2026112715 done (3/6) · 5,737 runs · match 95.96% · expected difference 1.52% · mismatch 1.64% · couldn't replay 0.89%
08:26:17 INFO    pulling     3 of 6 hours · 10,237 of 14,223 runs (71%) · 0.9 GB of rows · 66 runs/s · 6 MB/s · about 1 min left
08:26:17 INFO    in flight   2026112714 [#########...........]  46% quiet 1m 30s
08:26:17 INFO    in flight   2026112716 [#############.......]  67%
08:26:17 INFO    in flight   2026112717 [########............]  44%
08:26:47 WARNING hour 2026112714 pull STALLED · no new data for 2m 00s at 1,000 of 2,133 runs · the worker answers, the warehouse sends nothing · the tool keeps waiting
08:26:47 INFO    pulling     3 of 6 hours · 11,237 of 14,223 runs (79%) · 1.0 GB of rows · 53 runs/s · 3 MB/s · about 1 min left (1 hour stalled)
08:26:47 INFO    in flight   2026112714 [#########...........]  46% STALLED 2m 00s
08:26:47 INFO    in flight   2026112716 [################....]  84%
08:26:47 INFO    in flight   2026112717 [###########.........]  58%
...
08:27:43 INFO    hour 2026112714 pulled (6/6) · 2,133 runs · 0.18 GB of rows into 0.04 GB (4.6x) · 3m 59s
08:27:47 INFO    replaying   5 of 6 hours · 12,461 of 14,223 runs (87%) · 77 runs/s · about 1 min left
08:27:47 INFO    in flight   2026112714 [###.................]  17%
08:27:51 INFO    hour 2026112714 done (6/6) · 14,223 runs · match 96.09% · expected difference 1.48% · mismatch 1.62% · couldn't replay 0.81%
```

- **A bar has 20 places** and is rounded down, like the share next to it. It is drawn with `#` and `.`, so it reads the same on a console that is not UTF-8.
- **The bars are printed again at every interval.** They are not redrawn in place. Gradle passes on whole lines from the tool, and it owns the last line of the terminal for its own status (D17).
- **The price is more lines:** one for each hour in flight, so up to 5 lines every 30 seconds for a pull with 4 queries, where the default prints 2. That is why `lines` stays the default.
- **The word of an hour stands after its share,** as on the one line: `quiet 30 s`, `slow`, `STALLED 2m 00s`, and `starting` or `finishing` in place of the share.

### A stalled hour

From the run on the cold store above. The stand-in sends no rows for hour 2026112716 from about 19:12:10 on.

```text
19:12:08 INFO    pulling     4 of 8 hours · 83,089 of 155,622 runs (53%) · 18.9 GB of rows · 213 runs/s · 60 MB/s · about 6 min left
19:12:08 INFO    in flight   2026112716 48% · 2026112717 33% · 2026112718 22% · 2026112719 13%
19:12:38 INFO    pulling     4 of 8 hours · 87,089 of 155,622 runs (55%) · 20.2 GB of rows · 208 runs/s · 45 MB/s · about 6 min left
19:12:38 INFO    in flight   2026112716 48% quiet 30 s · 2026112717 41% · 2026112718 29% · 2026112719 13%
19:13:08 INFO    pulling     4 of 8 hours · 91,089 of 155,622 runs (58%) · 21.4 GB of rows · 208 runs/s · 39 MB/s · about 5 min left
19:13:08 INFO    in flight   2026112716 48% quiet 1m 00s · 2026112717 50% · 2026112718 29% · 2026112719 20%
19:13:26 INFO    hour 2026112715 done (4/8) · 55,089 runs · match 96.08% · expected difference 1.54% · mismatch 1.60% · couldn't replay 0.77%
19:13:38 INFO    pulling     4 of 8 hours · 95,089 of 155,622 runs (61%) · 22.3 GB of rows · 189 runs/s · 33 MB/s · about 5 min left
19:13:38 INFO    in flight   2026112716 48% quiet 1m 30s · 2026112717 50% · 2026112718 36% · 2026112719 27%
19:14:08 WARNING hour 2026112716 pull STALLED · no new data for 2m 00s at 10,000 of 20,651 runs · the worker answers, the warehouse sends nothing · the tool keeps waiting
19:14:08 INFO    pulling     4 of 8 hours · 101,089 of 155,622 runs (64%) · 23.3 GB of rows · 161 runs/s · 34 MB/s · about 5 min left (1 hour stalled)
19:14:08 INFO    in flight   2026112716 48% STALLED 2m 00s · 2026112717 58% · 2026112718 44% · 2026112719 34%
```

- **The hour first shows as `quiet`.** That is normal for up to 2 minutes.
- **At 2 minutes it gets one warning line.** The line says where the silence is, and that the tool keeps waiting.
- **The other three hours go on.** The time left no longer counts the stalled hour, and says so.

When rows come again, one line says it, and the hour is normal again:

```text
19:15:08 INFO    pulling     4 of 8 hours · 113,089 of 155,622 runs (72%) · 25.8 GB of rows · 161 runs/s · 45 MB/s · about 3 min left (1 hour stalled)
19:15:08 INFO    in flight   2026112716 48% STALLED 3m 00s · 2026112717 75% · 2026112718 58% · 2026112719 48%
19:15:38 INFO    hour 2026112716 pull moves again after 3m 00s without data
19:15:38 INFO    pulling     4 of 8 hours · 121,089 of 155,622 runs (77%) · 27.6 GB of rows · 193 runs/s · 63 MB/s · about 3 min left
19:15:38 INFO    in flight   2026112716 58% · 2026112717 83% · 2026112718 66% · 2026112719 55%
```

If no rows come, the tool keeps waiting and keeps saying so. This example is made up. The other hours are pulled, and the session waits for this one hour only:

```text
19:22:38 INFO    pulling     7 of 8 hours · 144,971 of 155,622 runs (93%) · 33.1 GB of rows · 0 runs/s · 0 MB/s · time left not known (1 hour stalled)
19:22:38 INFO    in flight   2026112716 48% STALLED 10m 30s
```

The hour then ends as it did before. When the driver cancels the query after its timeout of 10 minutes, the hour fails alone, with the line of a failed hour, and `-Preplay.rerun=2026112716` pulls it again. When the driver cannot cancel, these two lines keep coming, and the engineer ends the session with Ctrl-C.

### A warm store

Nothing is pulled, so the heartbeat is the replay from the start. This is a replay of the first 4 hours of the run above, from the store it left:

```text
19:23:30 INFO    replay      session 20261202-192330-8902 · agent sample · 2026112712 to 2026112716 (4 hours)
19:23:30 INFO    pre-checks  zone UTC · data root /tmp/replay-data · wiring and rules OK
19:23:30 INFO    store       4 hours already local · 0 hours to pull (0 runs, about 0.0 GB) · 46 GB free · 4 queries · 2 replay workers
19:23:35 INFO    replaying   0 of 4 hours · 216 of 55,089 runs (0%) · time left not known
19:23:35 INFO    in flight   2026112712 1% · 2026112713 0%
19:24:05 INFO    replaying   0 of 4 hours · 8,447 of 55,089 runs (15%) · 241 runs/s · about 3 min left
19:24:05 INFO    in flight   2026112712 48% · 2026112713 28%
19:24:34 INFO    hour 2026112712 done (1/4) · 10,254 runs · match 95.95% · expected difference 1.67% · mismatch 1.56% · couldn't replay 0.82%
19:24:35 INFO    replaying   1 of 4 hours · 19,157 of 55,089 runs (34%) · 295 runs/s · about 2 min left
19:24:35 INFO    in flight   2026112713 72% · 2026112714 starting
19:24:53 INFO    hour 2026112713 done (2/4) · 22,485 runs · match 96.07% · expected difference 1.60% · mismatch 1.61% · couldn't replay 0.72%
19:25:05 INFO    replaying   2 of 4 hours · 27,951 of 55,089 runs (50%) · 294 runs/s · about 2 min left
19:25:05 INFO    in flight   2026112714 29% · 2026112715 6%
19:25:35 INFO    replaying   2 of 4 hours · 37,188 of 55,089 runs (67%) · 308 runs/s · about 1 min left
19:25:35 INFO    in flight   2026112714 62% · 2026112715 30%
19:26:05 INFO    replaying   2 of 4 hours · 46,442 of 55,089 runs (84%) · 317 runs/s · about 1 min left
19:26:05 INFO    in flight   2026112714 93% · 2026112715 56%
19:26:08 INFO    hour 2026112714 done (3/4) · 37,413 runs · match 96.13% · expected difference 1.57% · mismatch 1.56% · couldn't replay 0.74%
19:26:35 INFO    replaying   3 of 4 hours · 51,526 of 55,089 runs (93%) · 270 runs/s · about 1 min left
19:26:35 INFO    in flight   2026112715 79%
19:26:59 INFO    hour 2026112715 done (4/4) · 55,089 runs · match 96.08% · expected difference 1.54% · mismatch 1.60% · couldn't replay 0.77%
19:27:00 INFO    result      55,089 recorded runs · Match 52,932 (96.08%) · Expected difference 851 (1.54%) · Mismatch 883 (1.60%) · Couldn't replay 423 (0.77%)
```

### The pre-check on a long window

The count before a first pull of 14 days, in a dry run with small hours (`-Preplay.mock.runsPerHour=600`). Before the change the console was silent until the `pre-checks` line, here for 88 seconds.

```text
19:27:12 INFO    replay      session 20261202-192712-d4f8 · agent sample · 2026111400 to 2026112800 (336 hours)
19:27:42 INFO    pre-checks  counting runs · 116 of 336 hours · 68,143 runs so far
19:28:12 INFO    pre-checks  counting runs · 232 of 336 hours · 137,368 runs so far
19:28:40 INFO    pre-checks  zone UTC · data root /tmp/replay-data · wiring and rules OK
19:28:40 INFO    store       0 hours already local · 336 hours to pull (201,507 runs, about 10.4 GB) · 46 GB free · 4 queries · 2 replay workers
19:28:40 INFO    dry run     nothing was pulled or replayed
```

## 7.7 The requirement

The requirement is **R16 Live progress**, in [0-requirements.md, section 2.1](0-requirements.md#21-functional). Its text was agreed with this design.

Where the other documents hold it:

| Document | Section | What is there |
|---|---|---|
| [1-user-journey.md](1-user-journey.md) | 1.4, step 1, and 1.5 | The lines in the journey, and the row "A pull sends nothing for 2 minutes" |
| [2-architecture.md](2-architecture.md) | 2.4, 2.5, 2.11, 2.16 | The progress file in the process model and in the layout, the five settings, the row for R16 |
| [3-decisions.md](3-decisions.md) | D16 to D19 | The decisions |
| [4-code-design.md](4-code-design.md) | 4.3, 4.4, 4.6, 4.8 | The package `replay.progress`, the classes on the path of a run, the knobs of the stand-in warehouse, the status |

## 7.8 Classes that changed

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
| `ReplaySettings`, `ReplayOptions`, `reference.conf` | The five settings, the three options, the checks at start-up |
| `SyntheticRunSource`, `SourceModel` | The stand-in warehouse delivers rows as a real one does: nothing during the fixed cost of a query, then one run after the other over the rest of its time. Before, it made all rows of a batch at once and slept afterwards. And three new knobs hold one hour: it stops sending rows after a number of runs, for a number of seconds. Section 7.9 uses both |

### Not changed

- **The interface to the warehouse.** `RunSource` and `RowSink` stay as they are, so the organisation's own source needs no change. `WarehouseRunSource`, `WarehouseRepository` and `JdbcWarehouseRepository` keep their three statements (N2).
- **The files of a pack and of a report.** `PackWriter`, `PackManifest`, the report model and the HTML page.
- **The commands.** `ReplayCommand` is unchanged, and `ReplaySyncCommand` only passes one more value.
- **The logging helper and the Gradle script.** The lines go through `ReplayLogger` as before, and `gradle/replay-tasks.gradle.kts` passes the new options on like every other one.
- **The text of the `hour ... done` line, and the exit codes.**

## 7.9 How it is tested, and how to try it

### Specs

All of it runs on made-up data, with no warehouse (S5).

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

| To see | Add |
|---|---|
| A line every 10 seconds | `-Preplay.progressSeconds=10` |
| Only the lines for changes | `-Preplay.progressSeconds=0` |
| A bar for every hour in flight | `-Preplay.progressStyle=bars` |
| A stalled hour sooner | `-Preplay.stalledAfterSeconds=60` |
| Every hour slow, as in office hours | `-Preplay.mock.sourceModel.drift=3` |
| The replay lines from the start | Run the first command a second time: the store is warm then |
| What a worker reports | `cat ~/replay-data/sessions/<session>/units/<hour>/sync-progress.json` while it runs |

## 7.10 Left out, and open questions

Left out on purpose:

- **No bar that is redrawn in place, and no colours.** Whole lines only (D17). The style `bars` draws its bars with plain characters, on lines that are printed again at every interval.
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

Open questions:

- **The 2 minutes on the real warehouse.** Nobody has measured the longest normal silence there. See the first point above.
- **Long sessions.** A first pull of 14 days takes about 6 hours, which is about 720 pairs of lines at 30 seconds. Should the interval grow by itself after the first minutes, or is the setting enough? The design keeps one fixed interval, so that the engineer always knows when the next line is due.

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
| The hours in flight | Always on one line | On one line, or with `replay.progress.style=bars` a line with a bar for every hour | Asked for in the first test of the code: a row of bars is easier to scan than a row of numbers. It is option C of D17, as a choice. The default did not change |
| The end-to-end specs | Both commands hold an hour, stalled limit 1 s | `ReplaySyncCommandSpec` holds an hour, with a limit of 2 s. `ReplayCommandSpec` checks the lines without a held hour | Two reads have to see the silence, and one held hour of 5 seconds in the build is enough |

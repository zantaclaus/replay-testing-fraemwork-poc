# 7. Live progress for the pull

This document is a design. Nothing in it is built yet, and it changes no code.

It answers one question: **what does the engineer see while data streams from the warehouse?** It covers the commands `replay` and `replaySync`.

Read [2-architecture.md, section 2.4](2-architecture.md#24-process-model) first for the process model: one scheduler JVM, and one worker JVM for each step of each hour.

The design in short:

- **Workers report counts.** Every worker writes a small file every 2 seconds: the rows, bytes and runs it has so far.
- **The scheduler prints them.** Every 30 seconds it reads these files and prints two lines: the totals of the pull, and the hours in flight. The first lines come after 5 seconds.
- **Silence gets a name.** An hour with no new data for 2 minutes is reported as `STALLED`. After 15 minutes it is stopped and fails alone, and the other hours go on.
- **The constraints hold.** Whole lines only, counts only (S2), and no new warehouse query (N2).
- **The size of the change:** 6 new classes, 14 changed ones, 5 settings, one new requirement (R16). The interface to the warehouse does not change.

## 7.1 The problem

### What the console shows today

This is a real run of `replay` over 8 hours on a cold store. It ran on the stand-in warehouse with made-up data, with the source model in real time (`-Preplay.mock.sourceModel.timeScale=1`), on a machine with 4 cores. Only the paths are shortened.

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

### Why it is silent

1. **The line is written too late.** `Scheduler.run` prints `hour ... done` only when an hour is both pulled and replayed. `Scheduler.syncOnly` prints `hour ... in the store` only when the pack is complete.
2. **The workers do not speak to the console.** `WorkerLauncher` sends the output of a worker JVM to its step log. And the sync worker logs nothing while it pulls.
3. **The scheduler knows nothing about a worker that runs.** It waits in `Process.waitFor()`. It reads `unit.json` and the exit code, and both exist only at the end.
4. **A `done` line can wait for a free replay worker.** `Scheduler.run` prints the line as one more task on the replay queue. When all replay workers are busy, the line waits behind them. That is the 92 seconds of hour 17.

Three more gaps belong to the same problem:

- **The pre-check is silent too.** It counts the runs of every hour to pull, one query per hour and 4 at a time. For 14 days that is 336 queries with no line in between.
- **Nothing ends a worker that hangs.** `Process.waitFor()` has no limit. The query timeout (`replay.warehouse.queryTimeoutSeconds`, 600 s) ends a query that the driver can still cancel. It may not help when the connection itself is dead.
- **The design promised a line that was never built.** [1-user-journey.md, section 1.4](1-user-journey.md#step-1-ask-the-question-first-full-replay) shows a `progress` line. It has no speed, no time left and no hours in flight. This design replaces it.

Gradle's own status line shows that the task runs, and for how long. It cannot say whether the pull moves.

## 7.2 What the engineer must be able to see

| Question | What answers it on the console |
|---|---|
| Is it working at all? | Two lines at least every 30 seconds. `MB/s` counts the bytes of the last 30 seconds, and bytes arrive row by row |
| How far is it? | Hours pulled of hours to pull. Runs pulled of the runs the pre-check counted, with a percentage. Bytes received |
| How fast is it, and how long will it take? | Runs per second, MB per second, and an estimate of the time left |
| Which hours are in flight? | Each hour that is being pulled, with its own percentage |
| Is it slow, or is it stuck? | A slow pull still moves: its numbers grow, only more slowly. A stuck pull does not move: the hour is marked `quiet` and then `STALLED`, with the time it has been silent. A stalled hour gets a warning line that says what the tool will do |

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

These four decisions continue the list in [3-decisions.md](3-decisions.md). They move there when this design is agreed.

### D16. How the progress of a worker reaches the console

This is the main decision. The pull runs in a worker JVM, and the console belongs to the scheduler JVM.

| Option | Pros | Cons |
|---|---|---|
| **A. The scheduler watches the pack that is being built** (the size of the files in staging) | No change in the worker. No new file. | The pack grows once per batch, not per row. In the run of section 7.1 it stood still for about 35 seconds, then grew by about 85 MB. Inside a batch, a slow query and a dead one look the same. It shows no rows and no phase. The replay step has nothing similar to watch. |
| **B. The worker prints progress lines, and the scheduler passes its output on** (the worker inherits the console, or the scheduler reads a pipe) | The smallest change. No delay. | Every text a worker prints would reach the console. That includes an error message of the driver or of a decoder, which can quote recorded data (S2). To be safe the scheduler has to parse the lines and print only what it understands. Then the log text is a protocol. Totals, speed and time left over 4 workers still need one place that adds them up. A pipe also ties the processes together: a scheduler that does not read blocks the worker. |
| **C. The worker writes a small progress file, and the scheduler reads it on a timer** | It fits what is there: a worker already talks to the scheduler only through files in its unit folder (`unit.json`, `sync-heap.csv`), and it already has a 2 s timer for its heap. The file has a fixed set of number fields, so nothing recorded can get into it (S2). The scheduler reads when it wants to, so a busy scheduler never blocks a worker. A file that stops changing is a signal of its own: the worker JVM itself is stuck. A spec only has to write a file and read lines. The last state of a failed hour stays on disk. | The console is up to 2 s behind the worker. One more file per step in the layout. One small write every 2 s per worker. |
| **D. A channel between the processes** (a local socket, or JMX) | No delay. Typed. | Ports, a protocol and supervision code. A listening port can raise a firewall prompt on a laptop. It breaks the rule of section 2.4 that a worker talks to nobody. |

**Decision: C.**

### D17. What the console prints, and when

| Option | Pros | Cons |
|---|---|---|
| **A. A bar that is drawn again in place** | Known from download tools. Uses one line of the screen. | Not possible here. Gradle passes on whole lines from a `JavaExec` task, and it owns the last line of the terminal for its own status. In a file or a CI log every redraw becomes a line. |
| **B. A line per event:** every batch, every hour | Simple. Nothing to set. | When nothing happens, nothing is printed. That is exactly the case the engineer must be able to see. 14 days are about 3,700 batches. |
| **C. A block on a timer:** totals, then one line for every hour in flight | Complete. | With 4 pulls and 8 replays in flight that is up to 13 lines each time. The totals drown. |
| **D. Two kinds of lines.** On a timer: a totals line for the stage the session waits for, and a second line with the hours in flight. At once: a line when something changes (an hour is pulled, fails, stalls, moves again) | The timer lines are the heartbeat: while they come, the tool is alive, and they always say how far, how fast and how long. A change line carries what must not be missed. Two lines per interval. | A session of many hours prints many heartbeat lines: 120 pairs an hour at 30 s. The interval is a setting for that reason. |

**Decision: D**, every 30 seconds, with the first lines after 5 seconds.

- **The stage the session waits for** is the pull while hours remain to pull, and the replay after that. While the pull runs, the replay shows through its `hour ... done` lines, as today.
- **Every line has a label** (`pulling`, `in flight`, `replaying`), so each line can be read and searched on its own.
- **Why 30 seconds:** in the source model a batch of 2,000 runs takes 17 to 35 seconds. So nearly every line shows new runs, and the engineer waits half a minute at most to see that the pull is alive.

### D18. How slow and stalled are told apart

Between two batches a pull is silent for a while, and that is normal: the warehouse sends nothing during the fixed cost of a query. The question is how long a silence may last before the tool calls it a problem.

| Option | Pros | Cons |
|---|---|---|
| **A. Fixed limits, one setting each.** Stalled: no new data for 2 minutes. Slow: under half the speed of the other hours of this session | Easy to say and easy to test. The engineer can predict what the tool will call stalled. Nothing is stored. | A fixed limit can be wrong for a warehouse nobody has measured: too short gives a false alarm in a slow office hour. It is only a warning (see D19), and a setting. |
| **B. Limits from the probe.** `replayProbe` stores the fixed cost it measured, and stalled is a multiple of it | Fits the real warehouse. | A stored result that must exist and be fresh. The fixed cost drifts 2 to 4 times over the day anyway. More to explain. |
| **C. Limits learned in the session:** a multiple of the gaps seen so far | No setting. | It knows nothing in the first minutes, which is when the engineer watches. Hard to predict and to test. A connection that dies slowly teaches the tool that long gaps are normal. |

**Decision: A.**

Why 2 minutes: the longest normal silence is the fixed cost of a query. In the source model that is 8.3 s for one stream and 17 s for four. The drift over the day makes it 2 to 4 times longer: 35 to 69 seconds. The worst batch seen in production took about 35 seconds as a whole. Two minutes is well above all of these.

### D19. What the tool does about a stalled hour

| Option | Pros | Cons |
|---|---|---|
| **A. Only report it** | Nothing new can go wrong. | A worker with a dead connection waits for ever, and the session never ends. An overnight sync is found in the morning at 335 of 336 hours, still running. |
| **B. Report it, and stop that worker after a second, longer limit.** The hour fails alone (R12) and the other hours go on. Resume or rerun does it again | The session always ends. A stopped worker takes the path of any failed worker today, and its staging is removed (R15). | A limit that is too short stops a pull that was only very slow. So the limit is long (15 minutes), it lies above the query timeout, and it can be switched off. |
| **C. Stop it and start the hour again at once** | Nothing to do by hand. | It sends the same queries again to a warehouse that may be the cause. Retry counts and waiting times are new states to get right. Resume and rerun exist already. |

**Decision: B.** With the limit set to 0 the tool behaves like A.

- **The limit counts from the last data, not from the start of the hour.** Every row that arrives sets it back. So a pull that still receives rows is never stopped, however slow it is.
- **A stopped hour keeps nothing.** A pack enters the store only when its hour is complete. So the batches that were pulled before the silence are removed with the staging folder, and a rerun pulls the whole hour again. To go on inside an hour would be a new feature: the hour is the unit of work.
- **The query timeout of the driver comes first.** A query that the driver can cancel ends after 10 minutes, with the driver's message in the step log. The limit here is for the case where that does not work.
- **A socket timeout in the JDBC URL** covers part of this. But it depends on the driver, and the URL belongs to the organisation. The limit here holds for every source and for both steps.
- **The display works without this decision.** It can be agreed on its own.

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
 +--------------------------------+   one step)       |   WorkerLauncher.stop(hour)       |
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
- **Written every 2 seconds, also when nothing changed.** So a fresh `at` means that the worker JVM is alive.
- **`pid` guards against an old file.** After a resume, a file of the earlier worker may still lie there. The scheduler knows the process it started and ignores a file with another `pid`.
- **Runs move per batch, bytes move per row.** A run counts when its batch is complete, because only then is it in the pack. So `runsDone` moves in steps of the batch size, and `bytes` moves all the time. The console uses each for what it is good at.

### What the scheduler works out

| Number on the console | Rule |
|---|---|
| Hours | Sync workers that ended well, of the hours to pull. An hour that was in the store already is not counted. A failed hour is counted on the line: `5 of 8 hours · 1 failed` |
| Runs | The runs of the packs pulled in this session, plus `runsDone` of every pull in flight. The total is the pre-check's count |
| GB of rows | Payload bytes received, before compression: packs pulled, plus pulls in flight |
| MB/s | Bytes received since the line before, divided by the time since then. This is the number that shows the pull is alive right now |
| runs/s | The bytes received in the last 2 minutes, counted in runs, per second. A run counts as the average size of the runs written so far in this session (`bytesDone` by `runsDone`) |
| Time left | Runs still to pull, divided by runs/s. It is shown with runs/s, once the stage has run for 30 seconds and the first batch is written. Before that, and when the speed is 0, the line says `time left not known` |
| An hour in flight | Its key and the share of its runs that is done: `runsDone` of the pre-check's count for a pull, of `runsTotal` for a replay. Shares are rounded down, so an hour never shows 100% before it is done. Instead of the share it shows `starting` while the worker has not reported yet, and `finishing` in that phase |

- **The speed is measured in bytes and shown in runs.** Runs are written a batch at a time. A speed that counts written runs is 0 for half a minute and then jumps, and in the first minutes it is far too low. Bytes do not have that problem.
- **Time left is an estimate.** It assumes the speed of the last 2 minutes. The last hours of a window run with fewer than 4 streams, so the end can differ.
- **A stalled hour is left out of the time left,** and the line says so: `about 4 min left (1 hour stalled)`. When only stalled hours remain, it says `time left not known (1 hour stalled)`.
- **The replay has the same numbers, without bytes.** Its speed is the runs replayed in the last 2 minutes, per second. Hours that a resumed session finds finished count as replayed from the start.
- **One printer.** The reporter prints every progress line and every hour line, one after the other. So the two lines of a heartbeat always stay together.

### Slow, stalled, stopped

"Data" means: a row received, a batch written or a step to the next phase for a pull, and a run replayed for a replay. The scheduler compares the file of each hour with the one it read 30 seconds before.

| State | Rule | Shown as | What the tool does |
|---|---|---|---|
| Normal | New data since the line before | `62%` | Nothing |
| Quiet | No new data since the line before, for less than 2 minutes | `62% quiet 30 s` | Nothing. A query that starts is silent for a while |
| Slow | In flight for 2 minutes or more, and under half the usual speed. The speed of an hour is its MB received per second since it began. Usual is the median over the hours of this session, pulled or in flight. With fewer than 3 hours to compare, no hour is called slow | `62% slow` | Nothing. The time left already counts it |
| Stalled | No new data for `stalledAfterSeconds` (2 minutes) | `62% STALLED 2m 00s`, and one warning line | Waits |
| Stopped | No new data for `stopAfterSeconds` (15 minutes) | A warning line, then the line of a failed hour | Stops the worker. The hour fails alone (R12), its staging is removed (R15), the other hours go on |

- **An hour shows one word:** the first that applies of `STALLED`, `quiet` and `slow`.
- **The warning says where the silence is, and when the tool will act.** When the file is fresh but its counts stand still, the worker is alive and the warehouse sends nothing. When the file itself is old, the worker JVM does not answer.
- **Silence is counted in the scheduler's own reads,** so it grows in steps of the interval: 30 s, 1 minute, and so on. `STALLED 2m 00s` means at least 2 minutes. A read that comes much later than planned means the laptop slept. It counts as one interval. So waking the laptop does not stop every worker at once.
- **Both steps are watched all the time,** whatever the heartbeat shows. A run has a time limit of 2 s (N6). Two minutes without a replayed run mean that the replay worker itself hangs.
- **A stopped hour is a failed hour, nothing new.** `replay` still ends with exit code 0 and shows the hour as failed in the report. `replaySync` still ends with exit code 12 and names the hour. `-Preplay.resume=latest`, `-Preplay.rerun=<hour>` or a second `replaySync` pulls it again.
- **A side effect:** if row streaming does not work on the real warehouse ([5-data-handling-notes.md, section 5.2](5-data-handling-notes.md#52-jdbc-streaming-and-normal-fetch)), bytes arrive in one jump per query. The console then shows `quiet` on many lines, which is a hint to check it.

### Settings

Every limit is one setting, as everywhere else.

| Setting | Option | Default | Meaning |
|---|---|---|---|
| `replay.progress.intervalSeconds` | `-Preplay.progressSeconds` | 30 | The progress lines come this often. 0 prints only the lines for changes. The files are then still read every 30 s, to find a stalled hour |
| `replay.progress.workerIntervalMs` | none | 2000 | How often a worker writes its file |
| `replay.progress.stalledAfterSeconds` | `-Preplay.stalledAfterSeconds` | 120 | No new data for this long: the hour is stalled |
| `replay.progress.stopAfterSeconds` | `-Preplay.stopAfterSeconds` | 900 | No new data for this long: the worker is stopped. 0 never stops one |
| `replay.progress.slowBelow` | none | 0.5 | Under this share of the usual speed, an hour is slow |

Refused at start-up: an interval below 0, and a `stopAfterSeconds` that is not 0 and not above both `stalledAfterSeconds` and `replay.warehouse.queryTimeoutSeconds`. The driver's own timeout should come first, because it gives the better message.

### How the constraints are kept

| Constraint | How |
|---|---|
| Whole lines (Gradle `JavaExec`) | Every update is a line through the logging helper. Nothing is drawn again in place. The output reads the same in a terminal, under Gradle and in a file |
| Counts only (S2) | The file has number fields, an hour key and fixed words. The console prints only what is built from them. The text of a worker never reaches the console: a failed hour names its step log, as today |
| No new query (N2) | Section 7.3 |
| Data stays local (S1) | The file is in the session folder, under the data root |
| Memory (N3) | A worker keeps a few counters. The scheduler keeps the last files of the hours in flight |
| Isolation (R12) | The scheduler only reads. A worker that cannot write its file goes on pulling |
| Cleanup (R15) | The file is deleted with its session. The staging of a stopped worker is removed as for any failed hour |
| Speed (N1) | A counter per row, where a row is 54 KB on average. A file of about 200 bytes every 2 s per worker |

## 7.6 What the console shows

The lines that the tool prints today stay as they are. New are the lines `pulling`, `in flight`, `replaying` and `hour ... pulled`, and the lines about a stalled hour.

### `replay` on a cold store

This is the run of section 7.1 again, as the design shows it. The times of its batches, pulls and replays were recorded while it ran, and the sizes come from its manifests. Inside a batch the example follows the source model: no rows during the fixed cost of the query, then rows at an even pace. `...` marks lines that are left out here.

```text
17:21:13 INFO    replay      session 20261202-172113-b783 · agent sample · 2026112712 to 2026112720 (8 hours)
17:21:15 INFO    pre-checks  zone UTC · data root /tmp/replay-data · wiring and rules OK
17:21:15 INFO    store       0 hours already local · 8 hours to pull (155,622 runs, about 8.0 GB) · 59 GB free · 4 queries · 2 replay workers
17:21:20 INFO    pulling     0 of 8 hours · 0 of 155,622 runs (0%) · 0.0 GB of rows · 0 MB/s · time left not known
17:21:20 INFO    in flight   2026112712 0% · 2026112713 0% · 2026112714 0% · 2026112715 0%
17:21:50 INFO    pulling     0 of 8 hours · 0 of 155,622 runs (0%) · 1.4 GB of rows · 46 MB/s · time left not known
17:21:50 INFO    in flight   2026112712 0% · 2026112713 0% · 2026112714 0% · 2026112715 0%
17:22:20 INFO    pulling     0 of 8 hours · 8,000 of 155,622 runs (5%) · 2.6 GB of rows · 176 runs/s · 43 MB/s · about 14 min left
17:22:20 INFO    in flight   2026112712 19% · 2026112713 16% · 2026112714 13% · 2026112715 11%
17:22:50 INFO    pulling     0 of 8 hours · 16,000 of 155,622 runs (10%) · 3.9 GB of rows · 180 runs/s · 44 MB/s · about 13 min left
17:22:50 INFO    in flight   2026112712 39% · 2026112713 32% · 2026112714 26% · 2026112715 22%
17:23:20 INFO    pulling     0 of 8 hours · 24,000 of 155,622 runs (15%) · 5.5 GB of rows · 200 runs/s · 54 MB/s · about 11 min left
17:23:20 INFO    in flight   2026112712 58% · 2026112713 49% · 2026112714 40% · 2026112715 33%
17:23:50 INFO    pulling     0 of 8 hours · 32,000 of 155,622 runs (20%) · 7.3 GB of rows · 217 runs/s · 62 MB/s · about 9 min left
17:23:50 INFO    in flight   2026112712 78% · 2026112713 65% · 2026112714 53% · 2026112715 45%
17:24:20 INFO    pulling     0 of 8 hours · 40,000 of 155,622 runs (25%) · 9.1 GB of rows · 238 runs/s · 62 MB/s · about 8 min left
17:24:20 INFO    in flight   2026112712 97% · 2026112713 81% · 2026112714 66% · 2026112715 56%
17:24:35 INFO    hour 2026112712 pulled (1/8) · 10,254 runs · 2.33 GB of rows into 0.43 GB (5.5x) · 3m 18s
17:24:50 INFO    pulling     1 of 8 hours · 42,254 of 155,622 runs (27%) · 10.5 GB of rows · 240 runs/s · 45 MB/s · about 8 min left
17:24:50 INFO    in flight   2026112713 98% · 2026112714 66% · 2026112715 56% · 2026112716 0%
17:25:03 INFO    hour 2026112713 pulled (2/8) · 12,231 runs · 2.79 GB of rows into 0.51 GB (5.5x) · 3m 46s
17:25:20 INFO    pulling     2 of 8 hours · 48,485 of 155,622 runs (31%) · 11.6 GB of rows · 224 runs/s · 40 MB/s · about 8 min left
17:25:20 INFO    in flight   2026112714 80% · 2026112715 67% · 2026112716 9% · 2026112717 0%
17:25:38 INFO    hour 2026112712 done (1/8) · 10,254 runs · match 95.95% · expected difference 1.67% · mismatch 1.56% · couldn't replay 0.82%
...
17:33:07 INFO    hour 2026112716 done (5/8) · 75,740 runs · match 96.07% · expected difference 1.54% · mismatch 1.63% · couldn't replay 0.76%
17:33:18 INFO    hour 2026112718 pulled (7/8) · 27,166 runs · 6.17 GB of rows into 1.13 GB (5.5x) · 7m 25s
17:33:20 INFO    pulling     7 of 8 hours · 150,727 of 155,622 runs (96%) · 34.6 GB of rows · 175 runs/s · 44 MB/s · about 1 min left
17:33:20 INFO    in flight   2026112719 83%
17:33:50 INFO    pulling     7 of 8 hours · 154,727 of 155,622 runs (99%) · 35.3 GB of rows · 150 runs/s · 24 MB/s · about 1 min left
17:33:50 INFO    in flight   2026112719 96%
17:33:55 INFO    hour 2026112719 pulled (8/8) · 28,895 runs · 6.56 GB of rows into 1.20 GB (5.5x) · 7m 20s
17:34:20 INFO    replaying   5 of 8 hours · 105,254 of 155,622 runs (67%) · 282 runs/s · about 3 min left
17:34:20 INFO    in flight   2026112717 85% · 2026112718 33%
17:34:44 INFO    hour 2026112717 done (6/8) · 99,561 runs · match 96.01% · expected difference 1.56% · mismatch 1.67% · couldn't replay 0.77%
17:34:50 INFO    replaying   6 of 8 hours · 113,825 of 155,622 runs (73%) · 278 runs/s · about 3 min left
17:34:50 INFO    in flight   2026112718 50% · 2026112719 1%
...
17:37:50 INFO    replaying   7 of 8 hours · 154,124 of 155,622 runs (99%) · 183 runs/s · about 1 min left
17:37:50 INFO    in flight   2026112719 94%
17:38:00 INFO    hour 2026112719 done (8/8) · 155,622 runs · match 95.96% · expected difference 1.59% · mismatch 1.69% · couldn't replay 0.75%
17:38:00 INFO    result      155,622 recorded runs · Match 149,334 (95.96%) · Expected difference 2,482 (1.59%) · Mismatch 2,637 (1.69%) · Couldn't replay 1,169 (0.75%)
```

- **The first lines come after 5 seconds,** not after 4 minutes 23 seconds. After that, two lines come every 30 seconds.
- **The whole run prints 34 such pairs and 8 `pulled` lines,** next to the lines of today.
- **The line of hour 17 comes when its replay ends,** at 17:34:44.

### How to read a line

| On the line | Meaning |
|---|---|
| `pulling` | The totals of the pull. Printed while hours remain to pull |
| `2 of 8 hours` | Hours whose pack is complete and in the store, of the hours to pull |
| `48,485 of 155,622 runs (31%)` | Runs written to a pack, of the runs the pre-check counted. It moves a batch at a time |
| `11.6 GB of rows` | Payload bytes received so far, before compression. It is not the size on disk, which the `store` line estimates |
| `224 runs/s` | The speed of the last 2 minutes |
| `40 MB/s` | The bytes of the last 30 seconds. 0 means that no row arrived |
| `about 8 min left` | For the pull, at the speed of the last 2 minutes. The replay of the last hours comes after it |
| `in flight` | The hours that are pulled right now, each with the share of its runs that is in the pack |
| `2026112716 31% slow` | One word after the share gives the state of the hour: `quiet 30 s`, `slow` or `STALLED 2m 00s` (section 7.5) |
| `hour ... pulled (3/8)` | The pack of this hour is in the store: its runs, the bytes of its rows, its size on disk, and how long the pull took |
| `replaying` | The same totals for the replay, once no pull is left. Its `in flight` line shows the hours that are replayed right now |

### `replaySync`

The same pull under `replaySync`. Its line `hour ... in the store` becomes the `pulled` line, so that both commands say it in the same words.

```text
17:21:15 INFO    sync        agent sample · 2026112712 to 2026112720 · 0 hours already local · 8 hours to pull (155,622 runs, about 8.0 GB) · 4 queries · batch 2,000
17:21:20 INFO    pulling     0 of 8 hours · 0 of 155,622 runs (0%) · 0.0 GB of rows · 0 MB/s · time left not known
17:21:20 INFO    in flight   2026112712 0% · 2026112713 0% · 2026112714 0% · 2026112715 0%
...
17:24:20 INFO    pulling     0 of 8 hours · 40,000 of 155,622 runs (25%) · 9.1 GB of rows · 238 runs/s · 62 MB/s · about 8 min left
17:24:20 INFO    in flight   2026112712 97% · 2026112713 81% · 2026112714 66% · 2026112715 56%
17:24:35 INFO    hour 2026112712 pulled (1/8) · 10,254 runs · 2.33 GB of rows into 0.43 GB (5.5x) · 3m 18s
17:24:50 INFO    pulling     1 of 8 hours · 42,254 of 155,622 runs (27%) · 10.5 GB of rows · 240 runs/s · 45 MB/s · about 8 min left
17:24:50 INFO    in flight   2026112713 98% · 2026112714 66% · 2026112715 56% · 2026112716 0%
...
17:33:50 INFO    pulling     7 of 8 hours · 154,727 of 155,622 runs (99%) · 35.3 GB of rows · 150 runs/s · 24 MB/s · about 1 min left
17:33:50 INFO    in flight   2026112719 96%
17:33:55 INFO    hour 2026112719 pulled (8/8) · 28,895 runs · 6.56 GB of rows into 1.20 GB (5.5x) · 7m 20s
17:33:55 INFO    synced      8 hours · 155,622 runs in 760.4 s (205 runs/s) · 35.52 GB of rows into 6.48 GB of packs (5.5x) · store 6.48 GB
```

### A stalled hour

The same run with one made-up change: the warehouse sends no rows for hour 2026112716 after 17:27:45.

```text
17:27:50 INFO    pulling     4 of 8 hours · 83,089 of 155,622 runs (53%) · 19.1 GB of rows · 217 runs/s · 54 MB/s · about 6 min left
17:27:50 INFO    in flight   2026112716 48% · 2026112717 33% · 2026112718 22% · 2026112719 13%
17:28:20 INFO    pulling     4 of 8 hours · 87,089 of 155,622 runs (55%) · 20.3 GB of rows · 207 runs/s · 39 MB/s · about 6 min left
17:28:20 INFO    in flight   2026112716 48% quiet 30 s · 2026112717 41% · 2026112718 29% · 2026112719 13%
17:28:40 INFO    hour 2026112715 done (4/8) · 55,089 runs · match 96.08% · expected difference 1.54% · mismatch 1.60% · couldn't replay 0.77%
17:28:50 INFO    pulling     4 of 8 hours · 91,089 of 155,622 runs (58%) · 21.5 GB of rows · 197 runs/s · 41 MB/s · about 5 min left
17:28:50 INFO    in flight   2026112716 48% quiet 1m 00s · 2026112717 50% · 2026112718 29% · 2026112719 20%
17:29:20 INFO    pulling     4 of 8 hours · 97,089 of 155,622 runs (62%) · 22.6 GB of rows · 183 runs/s · 38 MB/s · about 5 min left
17:29:20 INFO    in flight   2026112716 48% quiet 1m 30s · 2026112717 58% · 2026112718 36% · 2026112719 27%
17:29:50 WARNING hour 2026112716 pull STALLED · no new data for 2m 00s at 10,000 of 20,651 runs · the worker answers, the warehouse sends nothing · the tool stops it at 17:42:50 if no data comes
17:29:50 INFO    pulling     4 of 8 hours · 103,089 of 155,622 runs (66%) · 23.7 GB of rows · 167 runs/s · 38 MB/s · about 4 min left (1 hour stalled)
17:29:50 INFO    in flight   2026112716 48% STALLED 2m 00s · 2026112717 67% · 2026112718 44% · 2026112719 34%
```

- **The hour first shows as `quiet`.** That is normal for up to 2 minutes.
- **At 2 minutes it gets one warning line.** The line says where the silence is, and when the tool will act.
- **The other three hours go on.** The time left no longer counts the stalled hour, and says so.

If rows come again, one line says it, and the hour is normal again:

```text
17:30:50 INFO    pulling     4 of 8 hours · 113,089 of 155,622 runs (72%) · 26.1 GB of rows · 168 runs/s · 40 MB/s · about 3 min left (1 hour stalled)
17:30:50 INFO    in flight   2026112716 48% STALLED 3m 00s · 2026112717 75% · 2026112718 58% · 2026112719 48%
17:31:20 INFO    hour 2026112716 pull moves again after 3m 00s without data
17:31:20 INFO    pulling     4 of 8 hours · 119,089 of 155,622 runs (76%) · 27.4 GB of rows · 176 runs/s · 45 MB/s · about 3 min left
17:31:20 INFO    in flight   2026112716 48% · 2026112717 83% · 2026112718 66% · 2026112719 55%
```

If no rows come, the tool stops the worker 15 minutes after the last data. By then the other hours are pulled and replayed. The hour fails alone, with the line a failed hour has today:

```text
17:42:20 INFO    pulling     7 of 8 hours · 144,971 of 155,622 runs (93%) · 33.1 GB of rows · 0 runs/s · 0 MB/s · time left not known (1 hour stalled)
17:42:20 INFO    in flight   2026112716 48% STALLED 14m 30s
17:42:50 WARNING hour 2026112716 pull stopped · no new data for 15m 00s at 10,000 of 20,651 runs · the other hours are not affected
17:42:50 INFO    hour 2026112716 done (8/8) · 155,622 runs · match 83.22% · expected difference 1.39% · mismatch 1.47% · couldn't replay 13.92% · FAILED: the sync worker was stopped after 15m 00s without data
```

The session then ends as today. The report shows the hour as failed, and `-Preplay.rerun=2026112716` pulls it again.

### A warm store

Nothing is pulled, so the heartbeat is the replay from the start. This example is made up from the replay times of the same run.

```text
17:52:41 INFO    replay      session 20261202-175241-c41d · agent sample · 2026112712 to 2026112720 (8 hours)
17:52:42 INFO    pre-checks  zone UTC · data root /tmp/replay-data · wiring and rules OK
17:52:42 INFO    store       8 hours already local · 0 hours to pull (0 runs, about 0.0 GB) · 53 GB free · 4 queries · 2 replay workers
17:52:48 INFO    replaying   0 of 8 hours · 646 of 155,622 runs (0%) · time left not known
17:52:48 INFO    in flight   2026112712 3% · 2026112713 2%
17:53:18 INFO    replaying   0 of 8 hours · 10,360 of 155,622 runs (6%) · 296 runs/s · about 8 min left
17:53:18 INFO    in flight   2026112712 53% · 2026112713 39%
17:53:46 INFO    hour 2026112712 done (1/8) · 10,254 runs · match 95.95% · expected difference 1.67% · mismatch 1.56% · couldn't replay 0.82%
17:53:48 INFO    replaying   1 of 8 hours · 19,733 of 155,622 runs (12%) · 304 runs/s · about 7 min left
17:53:48 INFO    in flight   2026112713 77% · 2026112714 0%
17:54:06 INFO    hour 2026112713 done (2/8) · 22,485 runs · match 96.07% · expected difference 1.60% · mismatch 1.61% · couldn't replay 0.72%
17:54:18 INFO    replaying   2 of 8 hours · 28,483 of 155,622 runs (18%) · 300 runs/s · about 7 min left
17:54:18 INFO    in flight   2026112714 31% · 2026112715 7%
...
```

### The pre-check on a long window

The count before a first pull of 14 days, with made-up numbers. Today these lines do not exist, and the console is silent until the `pre-checks` line.

```text
09:15:02 INFO    replay      session 20261128-091502-a3f1 · agent sample · 2026111400 to 2026112800 (336 hours)
09:15:32 INFO    pre-checks  counting runs · 112 of 295 hours · 1,974,300 runs so far
09:16:02 INFO    pre-checks  counting runs · 228 of 295 hours · 4,012,800 runs so far
09:16:20 INFO    pre-checks  zone UTC · data root /tmp/replay-data · wiring and rules OK
```

## 7.7 Requirement text for docs/0-requirements.md

To add to section 2.1, after R15:

> 16. **R16 Live progress:** while a session pulls or replays, the console shows that it moves, how far it is, and when something is wrong.
>     - **How often:** progress lines at least every 30 seconds while an hour is pulled or replayed, and the first ones within 10 seconds. The interval is one setting. The pre-check reports in the same way while it counts.
>     - **The pull:** hours pulled of the hours to pull, runs pulled of the runs that the pre-check counted, bytes received, the speed in runs and in MB per second, an estimate of the time left, and each hour in flight with its share.
>     - **The replay:** when no pull is left, the same for the replay: hours and runs replayed of the total, the speed, and an estimate of the time left.
>     - **Slow and stalled:** an hour that runs at under half the usual speed is marked slow. An hour with no new data for longer than a limit (default 2 minutes) is reported as stalled, with the time it has been silent. An hour with no new data for longer than a second limit (default 15 minutes) is stopped and fails alone (R12). Both limits are settings.
>     - **Whole lines:** every update is a complete line. Nothing is drawn again in place, so the output reads the same in a terminal, under Gradle and in a file.
>     - **Counts only:** a progress line holds counts, sizes, times, speeds, hour keys and fixed words. Never a payload, a run id, or a text that comes from recorded data or from an error of the warehouse (S2).
>     - **No extra load:** the progress is made from the rows that the pull receives anyway and from the counts of the pre-check. It adds no warehouse query (N2).

Other places to update when the design is built:

| Document | Section | Change |
|---|---|---|
| [0-requirements.md](0-requirements.md) | 7 | "R1-R15" becomes "R1-R16" |
| [1-user-journey.md](1-user-journey.md) | 1.4, step 1 | The example output of section 7.6 replaces the `progress` line |
| [1-user-journey.md](1-user-journey.md) | 1.5 | A new row: "A pull stalls" |
| [2-architecture.md](2-architecture.md) | 2.4 | "The scheduler only reads `unit.json` and the exit code" gains the progress file |
| [2-architecture.md](2-architecture.md) | 2.5, 2.11, 2.16 | The two new files, the five settings, the row for R16 |
| [3-decisions.md](3-decisions.md) | after D15 | D16 to D19 |
| [4-code-design.md](4-code-design.md) | 4.3, 4.4, 4.8 | The package `replay.progress`, the new classes, the status of R16 |
| [README.md](../README.md) | Commands, and the last section | The three options. "R1 to R15" becomes "R1 to R16" |

## 7.8 Classes that change

### New

| Class | Package | Its one job |
|---|---|---|
| `UnitProgress` | `replay.model` | What one worker reports: the fields of section 7.5, with their JSON codec. Pure data |
| `WorkerProgress` | `replay.progress` | In a worker: holds the counters, and writes the file every 2 s and once more when the step ends |
| `ProgressReader` | `replay.progress` | In the scheduler: reads the file of one step of one hour. A file that cannot be read, or that another process wrote, counts as no file |
| `ProgressView` | `replay.progress` | Pure: from the files, the plan and the clock to totals, speeds, time left and the state of every hour |
| `ProgressLines` | `replay.progress` | Pure: from that view to the lines of section 7.6 |
| `ProgressReporter` | `replay.session` | The timer in the scheduler JVM: read, work out, print. It prints a warning when an hour stalls, and asks `WorkerLauncher` to stop a worker at the second limit |

`replay.progress` is a new package. In the list of [4-code-design.md, section 4.3](4-code-design.md#43-packages-of-the-framework) it stands after `replay.store` and before `replay.sync`, so that `sync`, `replayer` and `session` may use it. It uses only `model`, `logging`, `config` and `store`.

### Changed

| Class | Change |
|---|---|
| `PackAssembler` | Counts every row and its bytes, and the runs of every complete batch, into `WorkerProgress` |
| `HourSync` | Sets the phase: `pulling` before the fetch, `finishing` after it |
| `HourReplay` | Reports the number of runs to replay, and every run it has replayed |
| `UnitWorkerCommand` | Starts `WorkerProgress` with the file of its step, where it starts `WorkerHeapSampler` today |
| `DataLayout` | The path of the progress file of a step |
| `WorkerLauncher` | Knows which process runs which step of which hour. A new `stop` for one worker: it asks the process to end, so that the worker's shutdown hook removes the half-built pack, and it kills the process if it has not ended after a few seconds. The hour then fails with the reason in its failure text |
| `Scheduler` | Tells the reporter which hours it has, and when a worker starts and ends. `syncOnly` takes the expected runs, which it does not get today. The hour lines go through the reporter. The `done` line is printed when the replay ends, and no longer as one more task on the replay queue |
| `ReplayCommand`, `ReplaySyncCommand` | Start and stop the reporter around the scheduler, as `ReplayCommand` does with `ResourceSampler`. `ReplaySyncCommand` passes the counts of the plan to `syncOnly` |
| `Prechecks` | Prints a `counting runs` line when 30 seconds have passed since its last line |
| `ReplaySettings`, `ReplayOptions`, `reference.conf` | The five settings, the three options, the checks at start-up |
| `SyntheticRunSource`, `SourceModel` | The stand-in warehouse delivers rows as a real one does: nothing during the fixed cost of a query, then the rows spread over the rest of its time. Today it makes all rows of a batch at once and sleeps afterwards. And one new knob: one hour stops sending rows after a number of runs, for a number of seconds. Section 7.9 uses both |

### Not changed

- **The interface to the warehouse.** `RunSource` and `RowSink` stay as they are, so the organisation's own source needs no change. `WarehouseRunSource`, `WarehouseRepository` and `JdbcWarehouseRepository` keep their three statements (N2).
- **The files of a pack and of a report.** `PackWriter`, `PackManifest`, the report model and the HTML page.
- **The logging helper and the Gradle script.** The lines go through `ReplayLogger` as today, and `gradle/replay-tasks.gradle.kts` passes the new options on like every other one.
- **The text of the `hour ... done` line, and the exit codes.**

## 7.9 How it is tested

All of it runs on made-up data, with no warehouse (S5).

| What | How |
|---|---|
| The numbers | `ProgressViewSpec` is pure: files, plan and clock in, a view out. It covers the speed windows, the time left with and without a stalled hour, and every state of section 7.5 at its limits |
| The text | `ProgressLinesSpec` compares whole lines. The lines of section 7.6 are its cases |
| Counts only | `UnitProgress` has no text field except the hour key and the fixed words, and `UnitProgressSpec` asserts its whole JSON |
| The file | `WorkerProgressSpec` and `ProgressReaderSpec` write and read in a temporary folder: half a file, a file of another process, no file |
| Stalled and stopped | `ProgressReporterSpec` with a mock `WorkerLauncher` and a clock it moves by hand: a warning once, `stop` once, nothing after a late read |
| End to end | `ReplaySyncCommandSpec` and `ReplayCommandSpec` gain a case each: the stand-in holds one hour for a few seconds, with the limits set to 1 s and 3 s. The log has a progress line, a stalled line and a failed hour, and the other hours are in the store |
| By hand | `-Preplay.mock.sourceModel.timeScale=1` makes the stand-in as slow as the model of the warehouse. The new knob makes one hour stall. `-Preplay.mock.sourceModel.drift=3` makes every hour slow |

## 7.10 Left out, and open questions

Left out on purpose:

- **No bar and no colours.** Whole lines only (D17).
- **No verdict shares in the heartbeat.** They stay on the `hour ... done` line, where they are today.
- **No exact total per hour from the worker.** A pull uses the pre-check's count of its hour. The worker could report the size of its own run id list, but that needs a new method on `RowSink`, which the organisation's source uses. The two counts come from the same query, so it is not worth a change of that interface.
- **No time estimate before the pull starts.** The journey shows "about 6 h at 4 queries" in the plan line. It needs the speed of earlier pulls. The manifests hold it (`runs` and `syncMs`), so it is a small step after this one.
- **No chart of the pull speed in the report.** The scheduler could add its totals to `resources.csv` later (R13).
- **No retry of a stopped hour** (D19, option C).
- **`replayRun` and `replayProbe`.** They are short commands, and they stay as they are.
- **The CI design.** It is the next task. Two things carry over. These lines hold counts only, so they are safe in a CI log. And in the captured run the separator `·` came out as `?`, because that console was not UTF-8. This is true for every line of the tool today, and a CI log can have the same problem.

Agreed in review:

- **The defaults of the display:** lines every 30 seconds, and stalled after 2 minutes. The first probe on the real warehouse should still check the 2 minutes: a good value is about three times the fixed cost of a query at 4 streams.

Open questions:

1. **Stopping a stalled hour (D19).** May the tool stop it by itself after 15 minutes, or should it only report it?
2. **Long sessions.** A first pull of 14 days takes about 6 hours, which is about 720 pairs of lines at 30 seconds. Should the interval grow by itself after the first minutes, or is the setting enough? The design keeps one fixed interval, so that the engineer always knows when the next line is due.

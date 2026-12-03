# 2. Architecture

Read [1-user-journey.md](1-user-journey.md) first for the words (recorded run, session, hour, pack, store, adapter, verdict).

## 2.1 The one idea

> **Recorded data does not depend on the code under test. Results do.**

So the framework splits into two halves that never mix:

- **Sync** talks to the warehouse and knows nothing about the code under test. It pulls each hour **once** into a local pack.
- **Replay** runs the code under test and never talks to the warehouse. It can run **many times** over the same packs.

Everything else in this document follows from that split.

## 2.2 Big picture

```
                  SYNC  (slow, once per hour of data, at most 4 warehouse queries)
 +-----------+    +--------------------------------------------------------+    +----------------------+
 | warehouse | -> | RunSource -> assemble rows into runs -> write pack     | -> |  STORE (local, bounded)|
 |  (SQL)    |    | list ids, fetch in batches, compress on arrival        |    |  one pack per hour    |
 +-----------+    +--------------------------------------------------------+    +----------+-----------+
                                                                                          |
                  REPLAY  (fast, once per code change, uses all laptop cores)              v
                  +----------------------------------------------------------------------------------+
                  | for each recorded run in the pack:                                               |
                  |   fakes answer from this run's recording                                         |
                  |   production wiring:  input mapper -> task handler -> output mapper              |
                  |   compare new output and calls with the recording, apply rules  ->  one verdict  |
                  +----------------------------------------------------------------------------------+
                                                   |
                  REPORT (seconds)                 v
                  +----------------------------------------------------------------------------------+
                  | merge all hours: verdict counts, groups by reason, rule hits, coverage, resources |
                  | -> report.json, report.md, report.html                                           |
                  +----------------------------------------------------------------------------------+
```

## 2.3 Stages and the unit of work

The unit of work is **one hour** of one agent. It matches the warehouse partitions, the pre-check ("does every hour have data?") and the smallest thing worth resuming.

| Stage | Scope | Input | Output | Runs when |
|---|---|---|---|---|
| Pre-checks | session | options, environment | go or a clear refusal | every command, before anything else |
| **Sync** | one hour | warehouse | one pack in the store | the hour is not in the store yet |
| **Replay** | one hour | one pack | `results.jsonl.gz`, `coverage.exec`, `unit.json` | every session |
| Coverage merge | session | all `coverage.exec` | merged coverage, gap list | after all hours |
| Report | session | all unit outputs | JSON, Markdown, HTML | after all hours, or on request |

Sync and replay overlap in time: an hour is replayed as soon as its pack is ready. A full session takes about as long as the slower of the two, not their sum.

## 2.4 Process model

```
./gradlew replay ...            Gradle task: configuration only, passes -Preplay.* through
      |
      v
 Scheduler JVM (1)              pre-checks, session state, two queues, resource sampler, progress, merge, report
      |
      +-- sync worker JVM       one per hour being pulled      at most `warehouse.maxConcurrentQueries` (4)
      +-- sync worker JVM       each has exactly one warehouse connection and runs its queries one by one
      |
      +-- replay worker JVM     one per hour being replayed    at most `replay.workers` (default: cores - 2, max 8)
      +-- replay worker JVM     each runs with the JaCoCo agent and a 1 GB heap, and replays runs one at a time
```

- **One child JVM per unit step.** A worker that runs out of memory or meets a corrupt file exits alone. The scheduler marks that hour failed and continues (R12).
- **The scheduler only reads files and the exit code** of each worker: `unit.json` when the worker has ended, and its progress file while it runs. Workers never talk to each other.
- **Progress goes through a file (R16).** A worker writes a few counts to its progress file every 2 s. The scheduler reads the files of the running workers on a timer and prints the progress lines. The design, with the options that were considered, is [7-live-progress.md](7-live-progress.md).
- **The same progress as one screen (R16).** A session that is started with `./gradlew -q --console=plain` shows the live panel: every second the scheduler draws one screen of plain text, in place, on the terminal of the session. Its lines then go only to the file `console.log` of the session, which every session writes. Without the two flags the scheduler prints the lines ([7-live-progress.md, section 7.12](7-live-progress.md#712-the-live-panel)).
- **Every JVM has a fixed heap of at most 1 GB** (N3). Heap dumps are switched off and refused (S4).
- **Workers replay runs one at a time.** Fakes then always know which recorded run is current, with no thread tricks. Parallelism comes from several worker JVMs.

## 2.5 Storage

Recorded data and results live under one **data root**, which must be outside any git work tree (S1). Default: `~/replay-data`.
Reports live next to the code, under the **report root**. Default: `build/reports/replay` in the agent's module.

```
<data root>/
  store/<agent>/<yyyyMMdd>/<HH>/        one pack per hour, shared by all sessions
      runs.jsonl.gz                     one line per recorded run, each line its own gzip member
      runs.idx                          run id -> byte offset and length (to read one run alone)
      manifest.json                     written last: counts, sizes, checksums, schema version
  staging/<session>/<yyyyMMddHH>/       a pack being built; deleted on success, failure and interrupt
  staging/<session>/owner.pid           the process that owns this staging folder; a dead owner means leftovers
  sessions/<session id>/
      session.json                      options, window, code fingerprint, state of every hour
      units/<yyyyMMddHH>/
          results.jsonl.gz              one line per recorded run: verdict, reason, differences
          coverage.exec                 JaCoCo data of this worker
          sync-heap.csv, replay-heap.csv the heap of each worker JVM, every 2 s
          sync-progress.json, replay-progress.json   counts of each worker JVM, replaced every 2 s (R16)
          unit.json                     written last: status, counts, timings, peak heap
          sync.log, replay.log          the output of the two worker JVMs of this hour
      resources.csv                     heap, process memory and disk over time
      console.log                       every line that the session printed, or would have printed under the live panel (R16)

<report root>/<session id>/             next to the code, in a folder that git ignores
      report.json, report.md, report.html, gaps.json
```

Design points:

- **A pack is plain gzip and JSON.** `gunzip -c runs.jsonl.gz | head -1` shows a recorded run. No custom binary format, no database.
- **One gzip member per run** means one run can be read alone (seek to the offset in `runs.idx`). That is what makes "reproduce one run" take seconds.
- **The manifest is written last.** A pack without a manifest does not exist. A crash can never leave a pack that looks complete.
- **Payloads are compressed as they arrive** from the warehouse. Raw rows never sit on disk, and never sit in memory uncompressed for longer than one row.
- **Packs belong to the store, results belong to a session.** Deleting a session never forces a new pull.
- **Rows are put in order locally.** Work items keep the order of their INPUT rows and calls the order of their `created_at`, because the warehouse returns rows unordered and a server-side `ORDER BY` is expensive.

## 2.6 How one recorded run is replayed

```
 pack --> RecordedRun
            |  1. out of scope?  (adapter rule)
            |  2. complete?      (every work item has an INPUT and an OUTPUT row)
            |  3. adapter decodes the recorded input state
            v
        CurrentRecording.begin(run)          the fakes now answer from this run only
            |
            |  4. production wiring (Guice), only boundaries replaced:
            |        state --input mapper--> input --task handler--> (outcome, output) --output mapper--> new state
            |     with the per-run time limit (2 s)
            v
        CurrentRecording.end()  -->  call ledger: matched, changed, missing, unrecorded, order
            |
            |  5. compare: new state vs recorded OUTPUT (per work item) + call ledger, then apply rules
            v
        one verdict with a reason  -->  results.jsonl.gz
```

The verdict is decided by the first row that applies:

| # | Situation | Verdict | Reason shown |
|---|---|---|---|
| 1 | The adapter marks the run out of scope | Couldn't replay | out of scope: adapter text |
| 2 | An INPUT or OUTPUT row is missing | Couldn't replay | missing data: which row |
| 3 | The recorded state cannot be decoded | Couldn't replay | bad input: decode error |
| 4 | The time limit is hit | Couldn't replay | timeout after `<last downstream call>` (N6) |
| 5 | The new path made a call that has no recording | Mismatch | unrecorded call `<dependency.method>` (R3) |
| 6 | The new path failed (exception, failed Future) | Mismatch | new-path error `<type>` after `<last call>` |
| 7 | Differences remain after the rules | Mismatch | the signature of the differences |
| 8 | Differences exist, all covered by approved "expected difference" rules | Expected difference | rule ids |
| 9 | No differences | Match | none |

Rows 1 to 4 mean "we could not judge the new path". Rows 5 to 7 mean "the new path is different or broken" (R2).

A **group** in the report is all runs with the same verdict and reason. For row 7 the reason is a signature such as `state /allocation/unitPrice changed + call notifier.notify missing`. Array indexes are replaced by `*`, so the same bug in different list positions lands in one group.

## 2.7 Strict downstream answers (R3, R4)

**Wiring.** The worker builds the agent's production Guice module and overrides only the boundary types with the adapter's fakes. Before the first run it walks the dependency graph of the mapper and handler classes:

- A boundary type (by default a type named `*Client`, `*Proxy` or `*Repository`) that has no fake stops the session at start-up and names the type. A real client is never built.
- Any other class is the real production class.

**Answering.** A fake is a normal Guice singleton that asks the framework for an answer:

```
recording.answer(dependency = "quota", method = "reserve", request = json)
```

The matcher looks only at the current run's recorded calls, in two steps:

1. **Exact:** the first unused recorded call with the same dependency, method and request. A recorded value that is a mask token (`***`) matches anything.
2. **Same shape:** otherwise the first unused call with the same dependency, method and the same JSON keys. The call is answered and marked **changed**, so the report shows which request values differ.
3. **Nothing matches:** the fake gets a failure, and the run becomes a Mismatch that names the call. No call ever reaches a real service.

When the run ends, the ledger gives the multiset comparison for free (R5):

| Ledger entry | Meaning |
|---|---|
| matched | the new path made the same call |
| changed | same call, different request values |
| missing | the legacy agent made this call, the new path did not |
| unrecorded | the new path made a call the legacy agent did not make |

Order is checked only for the pairs the adapter names ("`quota.reserve` before `notifier.notify`").

## 2.8 Comparison rules (R5)

A rule has an id, a path pattern, a kind, a reason and a status.

| Kind | Effect | Use it for |
|---|---|---|
| ignore | differences at the path are dropped | noise: timestamps, generated ids |
| expected difference | the difference is kept and marked as covered | an approved behaviour change |
| presence only | compare only whether a value exists on both sides | values that may vary |
| masked value | equal when the recorded value is a mask token | fields masked at the source |

- **Paths:** `state:/allocation/unitPrice`, `state:/history/*/at`, `call:quota.reserve:request/traceId`. `*` is one key or index, `**` is any depth.
- **Status:** only **approved** rules change a verdict. **Proposed** rules are evaluated and reported as "would cover N runs", to help the approval.
- **Refused at start-up:** a pattern with no literal key, a pattern that matches the root, or a call rule without a path inside `request` or `response`. So a rule can never hide a whole state or a whole call.
- **Reported:** hits per rule, and rules that never hit.

## 2.9 Speed (N1)

### What the source model says

| Fact from section 3.3 | What it means |
|---|---|
| A 500-run batch takes 7.5 to 10.4 s. A 250-run batch is about 2x slower per run. | Halving the batch does not halve the time. **Most of a query's cost is fixed**, not per run: `T(n) = F + c*n` with a large `F`. |
| 1, 2, 4 streams give 48, 68, 92 runs/s. | 4 streams give only 1.9x. **The warehouse is the bottleneck**, not the laptop. More streams will not help much, and N2 forbids them anyway. |
| Replay of one run has p99 about 1 ms. The pull is about 70% of the time. | The laptop is mostly waiting. Replay itself can use every core. |
| 14 days is 1 to 2 TB. | At a typical 100 MB/s link, 1.5 TB cannot arrive in less than about 4 h, whatever the queries look like. |

### The four levers

1. **Pull once.** The store removes the pull from every session after the first one.
2. **Fewer, larger queries.** The batch size becomes a setting, default 2,000 runs. Compress-on-arrival keeps the heap bounded.
3. **Use the laptop.** Replay runs on `replay.workers` JVMs, not on a hard cap of 4.
4. **Do not wait.** Replay starts on the first pack while the sync continues.

### What the design achieves

Pull time for 6 million runs (14 days), 4 concurrent queries, from `T(n) = F + c*n`:

| If "about 2x slower per run" really is | F | c per run | Batch 500 (today) | Batch 2,000 | 14 days | 7 days | One new day |
|---|---|---|---|---|---|---|---|
| 2.0x (all cost is fixed) | 10.4 s | 0 ms | 92 runs/s | 368 runs/s | 4.5 h | 2.3 h | 19 min |
| 1.8x | 8.3 s | 4.2 ms | 92 runs/s | 230 runs/s | 7.2 h | 3.6 h | 31 min |
| 1.6x | 6.2 s | 8.3 ms | 92 runs/s | 167 runs/s | 10.0 h | 5.0 h | 43 min |

- By the same model, today's shape (batch 500) needs about 18 h for 14 days. The 13 h in the requirements was measured at a faster time of day.
- At 368 runs/s the stream is about 100 MB/s, so the network becomes the limit. About 4 h is the floor for a first 14-day pull.

Time per session:

| Window | Today | This design, first session | This design, every later session |
|---|---|---|---|
| 7 days | about 6.5 h | 2.3 to 5 h (pull, once) | **about 35 min** |
| 14 days | about 13 h | 4.5 to 10 h (pull, once, overnight) | **about 70 min** |
| top-up of one new day | not possible | 20 to 45 min | not needed |

The "later session" numbers come from the measured replay stage of the current system (about 100 s per one-hour chunk in one JVM): 336 hours x 100 s = 9.3 JVM-hours, divided by 8 workers.

**Measured** on the stand-in warehouse with this model (details in [4-code-design.md](4-code-design.md#47-measurements)):

- Batch 500 pulled 90.6 runs/s with 4 streams, which reproduces today's 92. Batch 2,000 pulled 218 runs/s.
- Eight hours (155,622 runs): 13.8 min for the first session, **78 s for every later one**.
- On the light sample agent a later session projects to 18 min for 7 days and 36 min for 14 days.

### What it needs

- **Local disk for the store** (section 2.10). Without it, use `retain=none`: the design then behaves like today's pipeline, with only levers 2 to 4.
- **One calibration on the real warehouse.** We cannot measure it. `replayProbe` runs a few batches at sizes 250 to 5,000 and prints the real `F` and `c`. If `F` still dominates at 2,000, the next step is a whole-hour streaming query behind the same `RunSource` interface (see decision D2).
- **An overnight slot for the first sync.** Evenings are also when the warehouse is fastest (drift is 2 to 4x).

## 2.10 Memory and disk (N3, N4)

**Memory.** No step ever holds more than one batch or one run.

| JVM | Heap | Largest thing in memory |
|---|---|---|
| Scheduler | 1 GB cap, uses far less | counters per hour, group counters, at most 1,000 run ids per group |
| Sync worker | 1 GB cap | one batch of rows, already compressed (about 100 MB for 2,000 runs) |
| Replay worker | 1 GB cap | one recorded run (a few MB at most) and the production object graph |

**Disk.** Two modes, one setting (`replay.store.retain`):

| Mode | What stays on disk | Peak disk | Use when |
|---|---|---|---|
| `window` (default) | compressed packs for the hours in use | the store cap (`replay.store.maxGb`, default 200) + in-flight staging | the engineer iterates on code |
| `none` | nothing: a pack is deleted right after its replay | in-flight units only, like today (a few GB) | one-off runs, small disks, strict policy |

Store size is `raw bytes / compression ratio`:

| Window | Raw | At 5x | At 10x |
|---|---|---|---|
| 7 days | 712 GB | 142 GB | 71 GB |
| 14 days | 1 to 2 TB | 200 to 400 GB | 100 to 200 GB |

- JSON usually compresses 5 to 10x with gzip. The real ratio for these payloads is unknown until the first hour is synced.
- So the tool **measures the ratio on the first packs and re-checks the projection** against the cap. If the window does not fit, it stops before pulling more and says how many days fit.
- The store never exceeds its cap: the oldest hours are evicted first.
- If 14 days does not fit: store the OUTPUT state as a delta of the INPUT state (they are mostly equal, about -40%), or request zstd (decision D3).

## 2.11 Limits: one setting each

| Limit | Setting | Option | Default |
|---|---|---|---|
| Concurrent warehouse queries (N2) | `replay.warehouse.maxConcurrentQueries` | `-Preplay.warehouseQueries` | 4 |
| Runs per fetch batch | `replay.sync.batchSize` | `-Preplay.batchSize` | 2000 |
| Parallel replay workers | `replay.workers` | `-Preplay.workers` | cores - 2, at most 8 |
| Heap per JVM (N3) | `replay.jvm.heapMb` | none | 1024 |
| Time limit per run (N6) | `replay.runTimeLimitMs` | `-Preplay.runTimeLimitMs` | 2000 |
| Store size (N4) | `replay.store.maxGb` | `-Preplay.storeMaxGb` | 200 |
| Keep packs or not | `replay.store.retain` | `-Preplay.retain` | window |
| Production time zone (N5) | `replay.productionZone` | none | set by the organisation |
| Data root (S1) | `replay.dataRoot` | `-Preplay.dataRoot` | `~/replay-data` |
| Report root (S1) | `replay.report.root` | `-Preplay.reportRoot` | `build/reports/replay` in the agent's module |
| Source folders for the coverage view | `replay.coverage.sourceRoots` | `-Preplay.sourceRoots` | `src/main/scala,src/main/java` in the agent's module |
| Seconds between progress lines (R16) | `replay.progress.intervalSeconds` | `-Preplay.progressSeconds` | 30. 0 prints only the lines for changes |
| How often a worker writes its progress file | `replay.progress.workerIntervalMs` | none | 2000 |
| Silence after which an hour is stalled (R16) | `replay.progress.stalledAfterSeconds` | `-Preplay.stalledAfterSeconds` | 120 |
| Share of the usual speed under which an hour is slow | `replay.progress.slowBelow` | none | 0.5 |
| How often the scheduler draws the live panel, for a session that is started with `-q --console=plain` (R16) | `replay.progress.panelIntervalMs` | none | 1000. 0 draws no panel |

The N2 cap is enforced in one place: the scheduler starts at most that many sync workers, and each worker has exactly one connection.

## 2.12 Coverage (R6, R7)

1. Each replay worker runs with the JaCoCo agent, limited to the adapter's scope (packages plus named helper classes).
2. Before the session starts, every scope entry must match at least one class. An entry that matches nothing is a setup error.
3. After all hours, the `coverage.exec` files are merged and analysed against the class files in scope.
4. The gap list holds lines never run and lines only partly run. Compiler-generated code is filtered out. For Scala that is: case-class and companion methods, default-argument methods, static forwarders, the "no case matched" branch of a match, and the null check in front of every `==`. Spec classes that share a package with the scope are left out.
5. The same analysis gives every source line with code one of three states: covered, partly run, never run. The report shows each source file of the scope with its lines marked this way, as a usual coverage report does. One source line can hold code of several classes. It is covered only when all of that code ran.
6. The source text comes from the folders in `replay.coverage.sourceRoots`. A class file knows the name of its source file but not its folder, so the package clause of the file decides when two files share a name.

The coverage verdict is a pure function:

| Condition | Result |
|---|---|
| Only selected runs were replayed (`runsOf`) | no verdict: not the full window |
| The window is less than 3 full days | no verdict: window too short |
| Not all hours are done | no verdict: N hours unfinished |
| Error share is above 1% | no verdict: error share x% |
| Coverage was not measured | no verdict: no coverage data |
| All of the above pass, and the gap list is empty | **covered** |
| All of the above pass, and the gap list is not empty | **not covered**, with the gap list |

## 2.13 Resume, isolation, cleanup (R11, R12, R15)

- **Resume.** `session.json` records the state of every hour. Resume redoes only hours that are not done. An hour that failed leaves its summary too, so that the reports can be written again with the hour in them.
- **"latest".** Where a command takes a session id, `latest` means the newest session of the agent named in the command, by the time it started. All agents share the sessions folder, and a session of another agent is refused.
- **Fingerprint.** A SHA-256 over the replay runtime classpath is stored at session start. Resume recomputes it and refuses when it differs. The user then starts a new session, which reuses the store.
- **Packs are not tied to the fingerprint**, because recorded data does not depend on the code. They are tied to the pack schema version and the adapter's data config.
- **Isolation.** One hour, one process. A failed worker fails its hour only. The hour's runs are counted as "Couldn't replay: unit failed".
- **Cleanup.**
  - Staging is deleted when a sync unit ends, whatever the outcome, and by a shutdown hook on interrupt. The hook first stops every worker and waits until they have ended, and no worker starts after it.
  - The commands `replay`, `replaySync` and `replayClean` first sweep staging left by a dead process, sessions older than 7 days, and packs unused for 7 days. A dry run sweeps nothing. The other commands only read, so they never delete what they are about to report or compare.
  - When a session starts and the store would outgrow its cap, packs of hours outside the session's window are evicted, oldest first. The pre-check only decides whether that makes enough room. If it does not, the session is refused and nothing is deleted.
  - With `retain=none`, a pack is deleted as soon as its replay unit ends, whatever the outcome.

## 2.14 Security and data handling (S1 to S5)

| Rule | How |
|---|---|
| S1 data stays local | One data root. The tool resolves its real path and refuses it when it or any parent has a `.git` entry. Reports are written next to the code, and a report holds no raw payload (S2). The tool asks git (`git check-ignore`) whether the report folder is ignored, and refuses to start when it is not, or when git cannot answer. So a report is never committed. |
| S2 personal identifiers | `subject_id` is read into `NoPrint[Long]`. `toString` prints `<no-print>`, there is no JSON encoder for reports, and the logging helper refuses it. Reports show values only for paths on the adapter's allowlist. Other values show as type and length. |
| S3 credentials | The login is read from `REPLAY_WAREHOUSE_USER` and `REPLAY_WAREHOUSE_PASSWORD` only, and the password is held in a no-print value. A JDBC URL with credentials is refused. Any option whose name looks like a secret (`password`, `secret`, `token`, `key`, `credential`) is refused. |
| S4 no heap dumps | Workers start with heap dumps off. A JVM argument that asks for one is refused. Memory evidence is JVM metrics and process RSS only. |
| S5 synthetic test data | All specs and benchmarks use the synthetic source. It has no network access. |

## 2.15 Commands and exit codes (N7)

| Command | Purpose |
|---|---|
| `replay` | The full pipeline: pre-checks, sync what is missing, replay, coverage, report. Supports `resume`, `rerun`, `dryRun`, `runsOf`. |
| `replaySync` | Only fill the store for a window (for example overnight). |
| `replayRun` | Reproduce a few runs by id (R9). |
| `replayCompare` | Compare the results of two sessions (R9). |
| `replayReport` | Rebuild the reports of a session without replaying. |
| `replayProbe` | Measure the warehouse: the time of a fetch batch at several sizes, with one stream. |
| `replayClean` | Delete sessions, packs or everything, on request. |

All options are `-Preplay.<name>=...`.

| Exit code | Meaning |
|---|---|
| 0 | Finished. Mismatches do not change the exit code. |
| 10 | Setup error: bad option, unknown adapter, wrong time zone, secret-like option, data root inside git, report folder that git does not ignore, boundary without a fake, a new path that cannot be built, a session that cannot be read or belongs to another agent. |
| 11 | Pre-check failed: an hour without data, not enough disk. |
| 12 | I/O error: warehouse or disk. |
| 13 | Resume refused: the code fingerprint changed, or the session to resume cannot be read. |
| 20 | Fatal internal error. |
| 130 | Interrupted. |

Gradle itself exits with 1 when a `JavaExec` task fails, and prints the tool's code ("finished with non-zero exit value 10"). A script that needs the exact code calls the `main` class directly.

## 2.16 How each requirement is met

The requirements themselves are in [0-requirements.md](0-requirements.md).

| Id | Requirement | How |
|---|---|---|
| R1 | Full window, no sampling | Every hour of the window is a unit. Every run in a pack is replayed. Run counts are checked against the warehouse count. |
| R2 | One verdict with a reason | The decision table in 2.6. One line per run in `results.jsonl.gz`. |
| R3 | Strict downstream answers | `CurrentRecording` and the matcher in 2.7. Unrecorded calls fail the run and are named. |
| R4 | Production wiring | Production Guice module, boundary overrides only, graph audit before the first run. |
| R5 | Comparison | JSON state diff per work item, call ledger, order marks, rules with refusal checks (2.7, 2.8). |
| R6 | Coverage | JaCoCo agent per replay worker, merge, gap list, the source with every line marked, noise filter, scope check (2.12). |
| R7 | Coverage verdict | The pure decision table in 2.12. |
| R8 | Report | Versioned JSON, Markdown, self-contained HTML with groups, filters, reproduce commands, rule hits, coverage, resources. |
| R9 | Reproduce one run | `replayRun` reads single runs from the store through `runs.idx`. `replayCompare` compares two sessions. |
| R10 | Reusable | The `ReplayAdapter` contract, found by `ServiceLoader`, picked by `-Preplay.agent`. |
| R11 | Resume | `session.json`, per-hour state, classpath fingerprint (2.13). |
| R12 | Isolation | One child JVM per unit step (2.4). |
| R13 | Resource evidence | The scheduler samples its heap, the summed RSS of all JVMs and disk use every 5 s. Workers sample their heap every 2 s. Shown as inline SVG charts. |
| R14 | Pre-checks | Before any pull: every hour has data, free disk covers the projected store growth plus staging plus 20%. |
| R15 | Cleanup | No raw rows on disk. Staging removed on every outcome and on interrupt. 7-day sweep. `replayClean`. |
| R16 | Live progress | A progress file per worker, read by the scheduler on a timer. Every 30 s a totals line and a line with a bar for every hour in flight, a line when an hour is pulled, a warning when an hour sends nothing for 2 minutes. The same on one screen, on the terminal of the session, when it is started with `./gradlew -q --console=plain`: the scheduler draws the live panel every second, and the lines go to `console.log` (2.4, [7-live-progress.md](7-live-progress.md)). |
| N1 | Speed | Pull once, larger batches, more replay workers, replay while syncing (2.9). |
| N2 | Warehouse load | One setting, enforced by the scheduler (2.11). |
| N3 | Memory | Fixed 1 GB heap per JVM, streaming everywhere (2.10). |
| N4 | Disk | A bounded store with a stated cap, or `retain=none` (2.10). |
| N5 | Time zone | Every JVM is started in the production zone and checks it at start. Another zone is a setup error. |
| N6 | Run time limit | 2 s by default. The call ledger names the last downstream call. |
| N7 | Exit codes | The table in 2.15. |
| S1 to S5 | Security | The table in 2.14. |

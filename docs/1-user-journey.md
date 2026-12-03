# 1. User journey

This document describes how people use the replay framework, step by step.
It comes first because the architecture in [2-architecture.md](2-architecture.md) exists to make this journey short.

## 1.1 Words we use

The word "run" could mean two different things. We split them, and use each word for one thing only. [The requirements](0-requirements.md) use the same words.

| Word | Meaning |
|---|---|
| **Recorded run** | One task run of the legacy agent, as production recorded it: input rows, output rows, downstream calls. Identified by `run_id`. |
| **Session** | One execution of the replay tool over a time window. Has a session id and a folder of results. |
| **Hour** | One clock hour in the production time zone. It is the unit of work: everything is pulled, replayed, resumed and cleaned per hour. |
| **Pack** | The local, compressed copy of all recorded runs of one agent for one hour. Built once, replayed many times. |
| **Store** | The bounded local folder that holds packs. Lives outside any git work tree. |
| **Adapter** | The small class an agent team writes to plug their agent into the framework. |
| **Verdict** | The result for one recorded run: Match, Expected difference, Mismatch, or Couldn't replay. |

## 1.2 Who uses it

| Person | Goal | How often |
|---|---|---|
| **Migration engineer** | "Does my new task-handler path behave like the legacy agent? If not, where, and is my fix right?" | Many times a day |
| **Reviewer** (tech lead, QA) | "Is this migration safe to ship?" Reads one report. | Per milestone |
| **Adapter author** | "Plug a new agent in, without touching the framework." | Once per agent |

## 1.3 The three loops

The engineer works in three nested loops. The design goal is that each loop is as fast as it can be, and that only the first sync ever waits for the warehouse.

```
OUTER LOOP    per milestone   about 1 hour     replay the full 14 days  ->  report  ->  sign-off
  MIDDLE LOOP per fix         minutes          replay only the runs that were not Match last time
    INNER LOOP per edit       seconds          replay one or a few run ids, with a debugger
```

Today there is only the outer loop, it takes 6.5 to 13 hours, and it pulls 1 to 2 TB again every time.

## 1.4 Migration engineer journey

### Step 0: set up, once (5 minutes)

```bash
export REPLAY_WAREHOUSE_USER=...        # personal read-only login, environment only (S3)
export REPLAY_WAREHOUSE_PASSWORD=...
```

- The data root defaults to `~/replay-data`. It must be outside any git work tree, or the tool refuses to start (S1).
- Reports are written next to the code, in `<agent module>/build/reports/replay/<session>/`. Git must ignore that folder, or the tool refuses to start (S1).
- Nothing else to install. The Gradle wrapper brings everything.
- Once per warehouse, `./gradlew replayProbe -Preplay.agent=<agent> -Preplay.hour=<a busy hour>` times a few fetch batches and says which batch size pays off.

### Step 1: ask the question (first full replay)

```bash
./gradlew replay -Preplay.agent=sample -Preplay.days=14
```

What the engineer sees:

```
replay      session 20261128-0915-a3f1 · agent sample · 2026-11-14 00:00 to 2026-11-28 00:00 (336 hours)
pre-checks  zone OK · data root OK · login OK · 336 of 336 hours have data
            disk: store grows by about 180 GB (cap 200 GB) · free 610 GB · OK
store       41 hours already local · 295 hours to pull (about 5.2M runs, about 6 h at 4 queries)
live panel  start with ./gradlew -q --console=plain to see this session on one screen
pulling     86 of 295 hours · 1,547,040 of 5,204,300 runs (29%) · 354.2 GB of rows · 232 runs/s · 53 MB/s · about 4 h 23 min left
in flight   2026111715 [###############.....]  79%
in flight   2026111716 [###########.........]  56%
in flight   2026111717 [######..............]  34%
in flight   2026111718 [....................]   0%
hour 2026111715 pulled (87/295) · 17,640 runs · 4.01 GB of rows into 0.73 GB (5.5x) · 5m 06s
hour 2026111712 done (120/336) · 2,116,800 runs · match 97.9% · expected difference 1.4% · mismatch 0.6% · couldn't replay 0.1%
...
report      <agent module>/build/reports/replay/20261128-0915-a3f1/report.html
coverage    NOT COVERED: 37 lines never run, 12 partly run (14 days, error share 0.08%)
```

While the session runs, the console shows that it moves (R16):

- **A few lines every 30 seconds.** `pulling` gives the totals of the pull: hours, runs, bytes, speed and an estimate of the time left. Under it, every hour that is pulled right now has an `in flight` line, with its share as a bar and as a number. When no pull is left, the first line is `replaying`.
- **One line when an hour is pulled,** and one when it is replayed.
- **A warning when an hour sends nothing for 2 minutes.** See [section 1.5](#15-when-things-go-wrong).
- **The whole session on one screen, when it is started with two flags.** `./gradlew -q --console=plain replay ...` shows a live panel in place of these lines, on the same terminal: both stages, every hour in flight, the last changes and a map of the window, drawn again in place every second. The result lines are printed under the last screen. The lines of the session are then in the file `console.log` of its folder. The `live panel` line above says this to a session that prints lines.

Every line is explained in [7-live-progress.md, section 7.6](7-live-progress.md#76-what-the-console-shows), and the panel in [section 7.12](7-live-progress.md#712-the-live-panel).

What the tool does, in order:

1. **Pre-checks** (seconds, before any data is pulled): time zone, data root, login, every requested hour has data, enough free disk (R14).
2. **Sync**: pulls only the hours that are not in the local store yet. At most 4 warehouse queries at once (N2).
3. **Replay**: replays every recorded run of every hour (R1). Replay starts as soon as the first pack is ready. It does not wait for the sync to finish.
4. **Report**: one verdict per run, grouped by reason, plus coverage and resource charts.

Time:

- **First time for a window:** the sync dominates. It is a one-time, resumable, overnight job. See the numbers in [2-architecture.md, section 2.9](2-architecture.md#29-speed-n1).
- **Every time after:** the sync has nothing or little to do. The whole 14-day replay is about an hour.

A dry run prints the plan (hours to pull, time and disk estimates) and stops:

```bash
./gradlew replay -Preplay.agent=sample -Preplay.days=14 -Preplay.dryRun=true
```

### Step 2: read the report

The engineer opens `report.html` (self-contained, works offline). The navigation on the left leads to six views:

1. **Overview:** what a reader needs first.
   - The share and count of each verdict.
   - Runs that are not a Match per hour, or per day in a window longer than 3 days.
   - The **sign-off list**: did all hours finish, how many runs are a Mismatch, how many could not be replayed, the coverage verdict, and rules that were never used.
   - The largest groups, the coverage share, and time and memory.
2. **Not a Match:** every non-Match run belongs to one group. A group is "all runs with the same reason", for example:
   - `Mismatch · state /allocation/unitPrice changed` (1,204 runs)
   - `Mismatch · call notifier.notify missing` (312 runs)
   - `Couldn't replay · timeout after quota.reserve` (9 runs)

   Filters: by verdict, kind of reason, and text (reason, path, dependency, rule, hour). Opening a group shows what differs (path and kind of difference), up to 1,000 run ids, and one **reproduce command** to copy.
3. **Rules:** which comparison rules hit how often, and which rules were never used (candidates to delete).
4. **Coverage:** the verdict, then the source files in scope on the left and the source of one file on the right. Lines that ran are teal, lines that never ran are rose, lines that ran only in part are amber. Each marked line also carries a sign, so colour is not the only cue. Two buttons jump to the previous and next gap. The gap list below names each such line, and a click on a gap opens the file at that line.
5. **Resources:** heap, process memory and disk over time, and the settings of the session.
6. **Hours:** one row per hour with its state, counts, timings and sizes.

The page follows the light or dark setting of the system, and the reader can switch it in the top bar. The content has a fixed width and stands in the middle of the window. On a large screen a second switch lets it fill the window instead. The address of a view can be bookmarked, for example `report.html#coverage`.

The engineer picks the biggest group first.

### Step 3: inner loop, fix one group (seconds per try)

Copy the reproduce command from the group:

```bash
./gradlew replayRun -Preplay.agent=sample -Preplay.hour=2026112721 -Preplay.runIds=r-8f3a91,r-91bc02
```

- The runs come from the local store. No warehouse call, so this takes seconds.
- If the hour is not in the store (for example a run id from a colleague), the tool fetches just those runs by id.
- Output: the verdict and every difference for each run.
- `--debug-jvm` (a standard Gradle flag) makes the JVM wait for a debugger on port 5005, so the engineer can step through the new path with the recorded answers. `replayRun` replays in its own JVM for this reason.

The engineer edits the code and runs the same command again until the run is a Match.

### Step 4: middle loop, confirm the fix on everything that was wrong (minutes)

```bash
./gradlew replay -Preplay.agent=sample -Preplay.runsOf=latest -Preplay.verdicts=mismatch,couldnt
```

- Replays only the runs that were not Match in the previous session, from the local store.
- Answers "did my fix clear the whole group, and did it move runs into another group?" in minutes.

### Step 5: outer loop, confirm nothing else broke (about an hour)

```bash
./gradlew replay -Preplay.agent=sample -Preplay.days=14
./gradlew replayCompare -Preplay.base=20261128-0915-a3f1 -Preplay.head=latest
```

- The store is warm, so only the newest hours are pulled.
- `replayCompare` shows what moved between the two sessions:

```
fixed     1,516 runs   Mismatch -> Match
broken        0 runs   Match -> Mismatch
moved        12 runs   Mismatch (group A) -> Mismatch (group B)
```

### Step 6: sign-off

- All remaining differences are either fixed or covered by an **approved rule** with a reason.
- The coverage verdict says "covered", or the gap list explains what production traffic never exercised.
- The reviewer reads the same report. The report holds no raw payloads, only allowlisted fields (S2).

## 1.5 When things go wrong

| What happens | What the engineer sees | What they do |
|---|---|---|
| Laptop sleeps, Ctrl-C, crash | The session stops. Half-written data is deleted (R15). | `./gradlew replay -Preplay.resume=latest` redoes only unfinished hours (R11). |
| Code changed since the session started | Resume is refused, with both fingerprints. | Start a new session. It is cheap, because the store is already local. |
| One hour is bad (out of memory, corrupt pack) | That hour is marked failed with a reason. All other hours finish (R12). | `-Preplay.rerun=2026112721` repeats that one hour. |
| A pull sends nothing for 2 minutes | A warning names the hour and says how long it has been silent. Its `in flight` line reads `STALLED`, with the time. The other hours go on, and the tool keeps waiting (R16). | Wait: the hour may move again, or the driver ends its query after 10 minutes and the hour fails alone. Or press Ctrl-C and resume. `-Preplay.rerun=<hour>` pulls one hour again. |
| An hour has no data in the warehouse | Pre-check fails before any pull and lists the hours (R14). | Shorten or shift the window. |
| Not enough disk | Pre-check fails and says how many days fit. | Fewer days, a larger cap, or `-Preplay.retain=none`. |
| The new path calls something that was not recorded | The run is a Mismatch that names the call (R3). | Fix the new path, or it is a real behaviour change. |
| A boundary has no fake | The tool stops at start-up and names the boundary type (R4). | Add the fake to the adapter. |
| Wrong time zone, secret on the command line, data root inside git, report folder that git would commit | Refused at start-up with a setup exit code (N5, S3, S1). | Fix the setup. |

The tool exits non-zero only for setup, pre-check, I/O and fatal errors. Mismatches never fail the build (N7).

## 1.6 Housekeeping (nothing to do)

- Raw rows never touch the disk uncompressed. Half-built packs are deleted on success, on failure and on interrupt (R15).
- Sessions and reports older than 7 days are deleted when a `replay`, `replaySync` or `replayClean` command starts. The other commands only read.
- Packs unused for 7 days, or outside the store cap, are deleted oldest first.
- `./gradlew replayClean` deletes on request: one session, all sessions, the store, or everything.

## 1.7 Adapter author journey

| Step | What the author does |
|---|---|
| 1 | Write one class that implements `ReplayAdapter` in the agent module's test (or test-fixtures) source set. |
| 2 | Write one fake per downstream client. A fake answers from the current run's recording through one framework call. |
| 3 | Register the adapter in one line: `META-INF/services/replay.adapter.ReplayAdapter`. |
| 4 | Add the replay commands to the module in one line of its build file: `apply(from = rootProject.file("gradle/replay-tasks.gradle.kts"))`. |
| 5 | Try it on one hour: `./gradlew replay -Preplay.agent=<name> -Preplay.from=2026112710 -Preplay.to=2026112711`. |
| 6 | Add comparison rules for known noise (timestamps, generated ids) and approved changes. |

No framework change is needed (R10). The sample agent is the worked example: the branch `feature/sample-agent-adapter` adds it to the framework.

## 1.8 What changes for the user compared with today

| Today | With this design |
|---|---|
| 14 days takes about 13 h, so people run 3 to 7 days | 14 days is the default. After the first sync it takes about an hour |
| Every code change pulls 1 to 2 TB again | Data is pulled once. A code change only replays |
| Reproducing one run needs a fetch | It reads the local store, in seconds |
| One loop (full pipeline) | Three loops: seconds, minutes, an hour |
| A code change makes resume useless (must re-fetch) | A new session reuses the store |
| Parallel cap and batch size are fixed in code | Each is one setting |

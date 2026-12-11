# Replay testing framework

A framework that replays recorded production runs of a legacy agent through its rewritten task-handler path, answers every downstream call from the recording, and compares the result with what production recorded.

This repository holds the framework, its design, and a mock environment that needs no warehouse and no engine.

**This branch holds the framework alone.** It builds and runs its own specs, which replay a small test agent, but it needs a real agent before it can replay anything of yours. The branch `feature/sample-agent-adapter` adds a sample agent: it shows what an agent team writes to plug an agent in, and it is the end-to-end example that the documents use.

The folder `replay-app/` holds a demo of the Replay App: a web page with a button that starts a replay, a page for each replay, and the report. See [replay-app/README.md](replay-app/README.md). The demo is not part of the framework, and the numbers under "Status" count the framework alone. The demo adds 143 specs of its own to `./gradlew build`.

## Documents

| Document | Read it for |
|---|---|
| [docs/0-requirements.md](docs/0-requirements.md) | What the framework must do, and the rules its code follows. The ids R, N, S and C in code comments are defined here |
| [docs/1-user-journey.md](docs/1-user-journey.md) | Who uses the tool and how, step by step |
| [docs/2-architecture.md](docs/2-architecture.md) | Stages, processes, storage, speed, and how each requirement is met |
| [docs/3-decisions.md](docs/3-decisions.md) | Each main choice with its options, pros and cons, and the open questions |
| [docs/4-code-design.md](docs/4-code-design.md) | Code layout, the contracts, the mock environment, measurements, what is built |
| [docs/5-data-handling-notes.md](docs/5-data-handling-notes.md) | How data moves from the warehouse to the laptop, and how long it stays there |
| [docs/6-guide-for-the-porting-agent.md](docs/6-guide-for-the-porting-agent.md) | For an AI agent: how to carry the framework into the main repository and plug a real agent in |
| [docs/7-live-progress.md](docs/7-live-progress.md) | What the console shows while data is pulled and replayed, how to read each line, and the design behind it |

The documents use an agent named `sample` in their examples. That agent is on the branch `feature/sample-agent-adapter`.

## Build

You need JDK 21. Everything else comes with the Gradle wrapper.

Build, format check and all specs (about a minute):

```bash
./gradlew build
```

## Plug in an agent

An agent is replayed from its own Gradle module. The framework is on that module's test classpath only, never in production code. No framework change is needed.

| Step | What the agent team adds |
|---|---|
| 1 | The module in `settings.gradle.kts`, with `testImplementation(project(":replay-framework"))` in its build file |
| 2 | One class that implements `ReplayAdapter`: the agent's name, its data config, its production module, its task path, its coverage scope and its comparison rules |
| 3 | One fake per downstream client. A fake answers from the recording of the current run through one framework call |
| 4 | One line that registers the adapter: a file `META-INF/services/replay.adapter.ReplayAdapter` in the test resources |
| 5 | One line in the module's build file that adds the seven replay commands: `apply(from = rootProject.file("gradle/replay-tasks.gradle.kts"))` |

The contract is described in [docs/0-requirements.md, section 4](docs/0-requirements.md#4-adapter-contract-what-a-new-agent-provides) and [docs/4-code-design.md, section 4.5](docs/4-code-design.md#45-the-contracts). The branch `feature/sample-agent-adapter` is the worked example: its changes against this branch are exactly these five steps, plus synthetic data for the mock environment.

## Commands

Every command belongs to the agent's module, and every option is `-Preplay.<name>=<value>`. For example, a full replay of the last 14 days:

```bash
./gradlew :<agent-module>:replay -Preplay.agent=<agent> -Preplay.days=14
```

| Command | What it does |
|---|---|
| `replay` | Pre-checks, sync what is missing, replay every recorded run, report. Also resumes a session and repeats one hour |
| `replayRun` | Reproduce a few recorded runs by id. Add `--debug-jvm` to attach a debugger on port 5005 |
| `replayCompare` | Compare the results of two sessions: fixed, broken, moved |
| `replaySync` | Only fill the local store for a window, for example overnight. Nothing is replayed |
| `replayReport` | Write the reports of a session again, without replaying |
| `replayProbe` | Measure how the fetch time depends on the batch size |
| `replayClean` | Delete old data, or sessions and packs on request |

The options people use most:

| For | Option | What happens |
|---|---|---|
| A window | `-Preplay.days=14`, or `-Preplay.from=2026112700 -Preplay.to=2026112800` | the hours to replay, in the production time zone |
| A plan without doing anything | `-Preplay.dryRun=true` | hours to pull, estimated size |
| Resume | `-Preplay.resume=latest` | only unfinished hours run; refused if the code changed |
| One hour again | `-Preplay.rerun=2026112721` | that hour is repeated |
| Only what was wrong last time | `-Preplay.runsOf=latest -Preplay.verdicts=mismatch,couldnt` | replays only those recorded runs, from the local store |
| More or fewer warehouse queries | `-Preplay.warehouseQueries=4` | the one cap on concurrent queries |
| No local store | `-Preplay.retain=none` | every pack is deleted right after its replay |
| A small store | `-Preplay.storeMaxGb=50` | packs of older hours are evicted to make room |
| No coverage measurement | `-Preplay.coverage=false` | replay workers start without the coverage agent |
| The whole session on one screen | start with `./gradlew -q --console=plain` | a live panel is drawn in place on the terminal, and the lines go to `console.log` in the session folder. See [While it runs](#the-same-on-one-screen) |
| Progress lines more or less often | `-Preplay.progressSeconds=10` | the progress lines come every 10 seconds, not every 30. With 0, only the lines for changes are printed |
| Another limit for a stalled hour | `-Preplay.stalledAfterSeconds=300` | an hour with no new data for this long gets a warning. The default is 120 |
| Reports in another folder | `-Preplay.reportRoot=/some/folder` | inside a git work tree, a folder that git does not ignore is refused |
| The stand-in warehouse in real time | `-Preplay.mock.sourceModel.timeScale=1` | sync takes as long as [section 3.3 of the requirements](docs/0-requirements.md#33-observed-source-behaviour) says |

All settings, with their defaults, are in [reference.conf](replay-framework/src/main/resources/reference.conf).

## While it runs

A session says every 30 seconds how far it is. These lines are from a pull of 8 made-up hours, in which the stand-in warehouse held one hour back:

```
08:55:49 INFO    pulling     2 of 8 hours · 52,485 of 155,622 runs (33%) · 13.1 GB of rows · 214 runs/s · 52 MB/s · about 8 min left
08:55:49 INFO    in flight   2026112714 [##################..]  93%
08:55:49 INFO    in flight   2026112715 [###############.....]  79%
08:55:49 INFO    in flight   2026112716 [#...................]   9%
08:55:49 INFO    in flight   2026112717 [....................]   0%
08:55:53 INFO    hour 2026112714 pulled (3/8) · 14,928 runs · 3.39 GB of rows into 0.62 GB (5.5x) · 4m 36s
08:59:49 WARNING hour 2026112716 pull STALLED · no new data for 2m 00s at 10,000 of 20,651 runs · the worker answers, the warehouse sends nothing · the tool keeps waiting
```

- **`pulling`** has the totals: hours and runs pulled, bytes received, the speed, and an estimate of the time left. When no pull is left, the line is `replaying`.
- **`in flight`** is one line for every hour that is pulled right now. It has the share of the runs of the hour that is in the pack, as a bar and as a number.
- **The bars do not move in place.** They are plain characters on whole lines, and the lines are printed again every 30 seconds.
- **An hour with no new data for 2 minutes** gets a warning line, and its `in flight` line reads `STALLED`. The tool reports it and keeps waiting. It does not stop the hour.

Every line is explained in [docs/7-live-progress.md, section 7.6](docs/7-live-progress.md#76-what-the-console-shows).

### The same on one screen

Start the same command with two more flags, `-q --console=plain`, and the session shows a live panel in place of the lines:

```bash
./gradlew -q --console=plain :<agent-module>:replay -Preplay.agent=<agent> -Preplay.days=14
```

The panel is the whole session on one screen. It is on the terminal of the session, and it is drawn again in place every second. This is a real screen of a `replay` over the same 8 hours, in a later run, just after the held hour is reported as stalled:

```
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

- **One command in one terminal.** There is nothing else to start. When the session has ended, the last screen stays, and the result lines of the command are printed under it.
- **The lines are in a file.** While the panel is up, the lines of this section are not printed. Every session writes them to `console.log` in its session folder, with the panel and without it. A line under the last screen gives the path.
- **It needs `-q --console=plain`,** because Gradle passes a screen that is drawn in place on only with these two flags. Without them the session prints its lines, and one line that names the flags. The terminal must be 110 columns wide, and 30 lines show everything.
- **Not for a file or a CI log.** A session whose output is not a terminal is started without the two flags.

The panel is explained in [docs/7-live-progress.md, section 7.12](docs/7-live-progress.md#712-the-live-panel).

## The real warehouse

The JDBC source is built, and it has never been run against a real warehouse. To try it:

```bash
export REPLAY_WAREHOUSE_USER=...
```

```bash
export REPLAY_WAREHOUSE_PASSWORD=...
```

Then add `-Preplay.source=jdbc -Preplay.warehouse.url=jdbc:mysql://<host>:<port>/<database>` to a command, starting with `replayProbe`. The URL must not hold a login. Table names are the settings `replay.warehouse.taskTable` and `replay.warehouse.callTable`.

## Where data and reports go

```
~/replay-data/                                     recorded data and results, outside any repository
  store/<agent>/<yyyyMMdd>/<HH>/                   runs.jsonl.gz, runs.idx, manifest.json     one pack per hour
  sessions/<session>/                              session.json, resources.csv, console.log, units/<hour>/...

<agent-module>/build/reports/replay/<session>/     report.html, report.md, report.json, gaps.json
```

- **Recorded data stays outside the repository.** The data root is `~/replay-data` unless you pass `-Preplay.dataRoot=...`. A data root inside a git work tree is refused.
- **Reports are written next to the code.** The build folder is in `.gitignore`, so a report is never committed. `./gradlew clean` deletes the reports, and `replayReport` writes them again.

## Layout

```
engine-standin/                  stand-ins for the engine types (replay.engine)
replay-framework/                the framework (see docs/4-code-design.md, section 4.3, for the packages)
replay-app/                      a demo of the Replay App: a server and its pages (see replay-app/README.md)
gradle/replay-tasks.gradle.kts   the seven replay commands, for an agent module to apply
docs/                            the requirements and the design
```

## Status

Every functional, non-functional and security [requirement](docs/0-requirements.md) (R1 to R16, N1 to N7, S1 to S5) is built: the pipeline with child JVMs and the local store, strict downstream answers, rules and verdicts, coverage with a gap list and a line-by-line source view, resource charts, live progress as lines and as a live panel, cleanup and eviction, the JDBC source, and seven commands. `./gradlew build` runs 652 specs on this branch. One of them replays a small test agent end to end, worker JVMs included. The sample agent, with 19 more specs, is on the branch `feature/sample-agent-adapter`.

What is not proven:

- The JDBC source has never talked to a real warehouse. Its SQL is checked by specs only.
- The speed numbers for the pull come from a model of the warehouse.
- The live progress has only run on the stand-in warehouse. The limit for a stalled hour, 2 minutes without data, still has to be checked on the real one.
- A few weak points that the specs showed are not fixed. They are listed at the end of [docs/4-code-design.md, section 4.11](docs/4-code-design.md#411-defects-that-the-specs-found).

The full list is in [docs/4-code-design.md, section 4.8](docs/4-code-design.md#48-what-is-built-and-what-is-only-designed).

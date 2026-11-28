# Replay testing framework

A framework that replays recorded production runs of a legacy agent through its rewritten task-handler path, answers every downstream call from the recording, and compares the result with what production recorded.

This repository holds the framework, its design, and a mock environment that needs no warehouse and no engine.

**This branch adds a sample agent to the framework on `main`.** It shows what an agent team writes to plug an agent in, and it is the end-to-end example that the documents use.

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

## Quick start

You need JDK 21. Everything else comes with the Gradle wrapper.

Build, format check and all specs (about 30 seconds):

```bash
./gradlew build
```

Replay two small synthetic hours (about 10 seconds):

```bash
./gradlew :sample-agent:replay -Preplay.agent=sample -Preplay.from=2026112720 -Preplay.to=2026112722 -Preplay.mock.runsPerHour=600
```

The last log line is the path of `report.html`. Open it in a browser.

- **Reports are written next to the code:** `sample-agent/build/reports/replay/<session>/`. Change the folder with `-Preplay.reportRoot=...`.
- **Recorded data stays outside the repository:** the data root is `~/replay-data` unless you pass `-Preplay.dataRoot=...`.

## Try the three loops

**Outer loop: the same window again.** The hours are now in the local store, so nothing is pulled:

```bash
./gradlew :sample-agent:replay -Preplay.agent=sample -Preplay.from=2026112720 -Preplay.to=2026112722 -Preplay.mock.runsPerHour=600
```

**Inner loop: reproduce one run.** Copy a reproduce command from a group in the report, for example:

```bash
./gradlew :sample-agent:replayRun -Preplay.agent=sample -Preplay.hour=2026112720 -Preplay.runIds=r-2026112720-000346 -Preplay.mock.runsPerHour=600
```

Add `--debug-jvm` to attach a debugger on port 5005.

**Middle loop: replay only the runs that were not a Match last time:**

```bash
./gradlew :sample-agent:replay -Preplay.agent=sample -Preplay.runsOf=latest -Preplay.mock.runsPerHour=600
```

**Compare two sessions** (take the session ids from the log lines or from the folder names in `sample-agent/build/reports/replay/`):

```bash
./gradlew :sample-agent:replayCompare -Preplay.agent=sample -Preplay.base=<first session id> -Preplay.head=latest
```

**Fix a planted defect and see the group disappear.** The sample handler ([AllocationHandler.scala](sample-agent/src/main/scala/sample/agent/task/AllocationHandler.scala)) has five lines marked "Planted". Fix one, replay again, and run `replayCompare`: it lists the runs that are fixed, broken or moved.

**Other things to try:**

| Try | Command addition | What you see |
|---|---|---|
| A plan without doing anything | `-Preplay.dryRun=true` | hours to pull, estimated size |
| Resume | `-Preplay.resume=latest` | only unfinished hours run; refused if the code changed |
| The real warehouse timing | `-Preplay.mock.sourceModel.timeScale=1` | sync takes as long as [section 3.3 of the requirements](docs/0-requirements.md#33-observed-source-behaviour) says |
| Too many warehouse queries | `-Preplay.warehouseQueries=6` | the stand-in refuses, as a real limit would |
| A secret on the command line | `-Preplay.password=x` | refused at start-up |
| Another time zone | `-PreplayZone=Asia/Tokyo` | refused at start-up |
| No local store | `-Preplay.retain=none` | every pack is deleted right after its replay |
| No coverage measurement | `-Preplay.coverage=false` | replay workers start without the coverage agent |
| Coverage in the source | open a file in the "Coverage" part of the report | every line marked as covered, partly run or never run |
| Reports in another folder | `-Preplay.reportRoot=/some/folder` | inside a git work tree, a folder that git does not ignore is refused |
| A small store | `-Preplay.storeMaxGb=1` | packs of older hours are evicted to make room |
| Production scale | drop `-Preplay.mock.runsPerHour` | about 21,000 runs and 5 GB of synthetic rows per hour |

## The other commands

Fill the store only, for example overnight (add `-Preplay.dryRun=true` to see the plan first):

```bash
./gradlew :sample-agent:replaySync -Preplay.agent=sample -Preplay.from=2026112700 -Preplay.to=2026112706 -Preplay.mock.runsPerHour=600
```

Measure how the fetch time depends on the batch size, here against the modelled warehouse in real time (about 3 minutes):

```bash
./gradlew :sample-agent:replayProbe -Preplay.agent=sample -Preplay.hour=2026112716 -Preplay.mock.sourceModel.timeScale=1
```

Write the reports of the latest session again without replaying:

```bash
./gradlew :sample-agent:replayReport -Preplay.agent=sample
```

Delete what is old (add `-Preplay.session=<id>`, `-Preplay.sessions=true`, `-Preplay.store=true` or `-Preplay.all=true` to delete more):

```bash
./gradlew :sample-agent:replayClean -Preplay.agent=sample
```

## How the sample agent is plugged in

The changes of this branch against `main` are the five steps every agent team takes, plus synthetic data for the mock environment. No framework file is changed.

| Step | What is added | Where |
|---|---|---|
| 1 | The module, with the framework on its test classpath only | [settings.gradle.kts](settings.gradle.kts), [sample-agent/build.gradle.kts](sample-agent/build.gradle.kts) |
| 2 | One class that implements `ReplayAdapter`: the agent's name, its data config, its production module, its task path, its coverage scope and its comparison rules | [SampleReplayAdapter.scala](sample-agent/src/test/scala/sample/agent/replay/SampleReplayAdapter.scala) |
| 3 | One fake per downstream client. A fake answers from the recording of the current run | [Fakes.scala](sample-agent/src/test/scala/sample/agent/replay/Fakes.scala) |
| 4 | One line that registers the adapter | [META-INF/services/replay.adapter.ReplayAdapter](sample-agent/src/test/resources/META-INF/services/replay.adapter.ReplayAdapter) |
| 5 | One line that adds the seven replay commands to the module | the last line of [sample-agent/build.gradle.kts](sample-agent/build.gradle.kts) |

Only the sample needs the rest, because it has no real recordings:

- **The agent itself:** [sample-agent/src/main](sample-agent/src/main/scala/sample/agent), a small agent with three downstream clients and five planted defects.
- **Synthetic recordings:** [synthetic/](sample-agent/src/test/scala/sample/agent/replay/synthetic), what the legacy agent would have recorded, with a known verdict for every run.
- **The end-to-end spec:** [SampleReplayEndToEndSpec.scala](sample-agent/src/test/scala/sample/agent/replay/SampleReplayEndToEndSpec.scala), which replays a synthetic hour through every command and checks the report.

## The real warehouse

The JDBC source is built, and it has never been run against a real warehouse. To try it:

```bash
export REPLAY_WAREHOUSE_USER=...
```

```bash
export REPLAY_WAREHOUSE_PASSWORD=...
```

Then add `-Preplay.source=jdbc -Preplay.warehouse.url=jdbc:mysql://<host>:<port>/<database>` to a command, starting with `replayProbe`. The URL must not hold a login. Table names are the settings `replay.warehouse.taskTable` and `replay.warehouse.callTable`.

## Look inside the data

Everything on disk is JSON and gzip:

```bash
gunzip -c ~/replay-data/store/sample/20261127/20/runs.jsonl.gz | head -1 | python3 -m json.tool | head -40
```

```
~/replay-data/                                     recorded data and results, outside any repository
  store/sample/<yyyyMMdd>/<HH>/                    runs.jsonl.gz, runs.idx, manifest.json     one pack per hour
  sessions/<session>/                              session.json, resources.csv, units/<hour>/...

sample-agent/build/reports/replay/<session>/       report.html, report.md, report.json, gaps.json
```

The build folder is in `.gitignore`, so a report is never committed. `./gradlew clean` deletes the reports, and `replayReport` writes them again.

## Layout

```
engine-standin/                  stand-ins for the engine types (replay.engine)
replay-framework/                the framework (see docs/4-code-design.md, section 4.3, for the packages)
gradle/replay-tasks.gradle.kts   the seven replay commands, for an agent module to apply
sample-agent/                    src/main: a small agent with three downstream clients and five planted defects
                                 src/test: its replay adapter, fakes, synthetic legacy data, specs
docs/                            the requirements and the design
```

## Status

Every functional, non-functional and security [requirement](docs/0-requirements.md) (R1 to R15, N1 to N7, S1 to S5) is built and runs end to end on synthetic data: the pipeline with child JVMs and the local store, strict downstream answers, rules and verdicts, coverage with a gap list and a line-by-line source view, resource charts, cleanup and eviction, the JDBC source, and seven commands. `./gradlew build` runs 530 specs: 511 of the framework and 19 of the sample agent.

What is not proven here:

- The JDBC source has never talked to a real warehouse. Its SQL is checked by specs only.
- The speed numbers for the pull come from a model of the warehouse.
- A few weak points that the specs showed are not fixed. They are listed at the end of [docs/4-code-design.md, section 4.11](docs/4-code-design.md#411-defects-that-the-specs-found).

The full list is in [docs/4-code-design.md, section 4.8](docs/4-code-design.md#48-what-is-built-and-what-is-only-designed).

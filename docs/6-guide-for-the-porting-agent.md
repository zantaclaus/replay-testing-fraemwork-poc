# 6. Guide for an AI agent: carry the framework into the main repository

You are an AI coding agent. You work on a laptop that has the **main repository**: the one with the real workflow engine and the real agents. This repository is the **reference**: a finished replay framework, built against stand-ins.

This guide tells you how to bring the framework into the main repository and how to plug the first real agent in. Read the whole guide before you change anything.

## 6.1 The task

The reference has two branches:

| Branch | Holds | Use it as |
|---|---|---|
| `main` | The framework alone | What you carry into the main repository |
| `feature/sample-agent-adapter` | A sample agent plugged into the framework | The worked example of what an agent team adds |

Your work has three phases. Finish and report each phase before you start the next.

| Phase | Result | Needs the warehouse |
|---|---|---|
| **A** | The framework is one module of the main repository. Its 652 specs pass there. | No |
| **B** | The real agent's new task-handler path is plugged in through an adapter, and replays made-up data end to end. | No |
| **C** | Together with the human: the first replay of real recorded hours. | Yes |

You port. You do not redesign. When something in the main repository forces a different design, stop and report it (section 6.3).

## 6.2 Rules you must not break

These come from the requirements S1 to S5, N2 and N5 in [0-requirements.md](0-requirements.md). They also hold for what you write to the human.

1. **Recorded production data stays out.** It never enters a repository, a commit, a spec, a document, a log or a chat message. Describe a difference by its path and its kind. Never paste a recorded payload, a run's content or a personal identifier.
2. **The warehouse login is not yours to see.** It lives in two environment variables that the human sets in their own shell. Never print them, never put a login in a command line, a file or a URL, and never ask the human to paste it.
3. **Specs use made-up data only.**
4. **You never query the warehouse on your own.** Every command that uses the real warehouse needs the human's go-ahead first. Tell them the command, the hours and what it will read. Never raise the cap of 4 concurrent queries.
5. **Do not weaken a guard to make something pass.** The guards are: the git check on the data root and on the report folder, the time-zone check, the refusal of secret-like options, the refusal of heap dumps, the boundary audit, and the refusal of rules that are too wide. A guard that fires is information. Report it.
6. **Do not change the agent's production code to make a replay match.** A mismatch is a finding for the engineer.
7. **Do not approve comparison rules.** Add a rule with the status `Proposed` and a reason. A human approves it.
8. **Keep the requirement ids** (R, N, S, C) in the code comments. They are defined in [0-requirements.md](0-requirements.md).
9. **The reference is read-only for you.** Do not push to it.
10. **The main repository's own rules win** over this guide: its contribution rules, its ArchUnit rules, its agent instructions. Report every conflict.

## 6.3 When to stop and ask the human

- A library the framework needs is missing or not permitted in the main repository (the list is in section 6.7, step 2).
- The real engine types differ from the stand-ins in more than their names: another effect type, other retry behaviour, another way to pass the request context.
- An ArchUnit rule asks for a change of structure, not of a name or an annotation.
- The agent's production Guice module opens a connection, or starts a thread, when the injector is built.
- You would have to change a file outside the new framework module and the agent module's test source set.
- A framework spec fails after the port and your own changes do not explain it.
- You do not know how production spells a dependency, a method or a request. Do not guess (section 6.8, step 3).
- Anything in phase C.

## 6.4 Step 0: read the reference

Read in this order. Stop reading a document when you have what the right column names.

| Read | Take from it |
|---|---|
| `README.md` on `main` | What the framework is, and the five steps that plug an agent in |
| [0-requirements.md](0-requirements.md), sections 2, 4 and 6 | What must hold, the adapter contract, the code rules |
| [1-user-journey.md](1-user-journey.md), sections 1.1, 1.3, 1.4, 1.7 | The words (recorded run, session, hour, pack), and how an engineer uses the tool |
| [2-architecture.md](2-architecture.md), sections 2.1 to 2.7 | The one idea, the stages, the processes, the storage, how one run is replayed |
| [4-code-design.md](4-code-design.md), sections 4.2 to 4.5 | Modules, packages, the life of one run class by class, the contracts |
| [4-code-design.md](4-code-design.md), sections 4.9 and 4.10 | What changes in the main repository, and what is expected to break |
| [3-decisions.md](3-decisions.md) | Only when you wonder why something is the way it is. Do not decide again |

Then read the worked example as a diff:

```bash
git log --oneline main..feature/sample-agent-adapter
```

```bash
git diff main...feature/sample-agent-adapter -- . ':!README.md'
```

The commit "Plug the sample agent into the replay framework" is exactly what an agent team adds. No framework file changes in it.

There is a second, much smaller example on `main`: the framework's own test agent in `replay-framework/src/test/scala/replay/fixture`. Its end-to-end spec is `cli/ReplayCommandSpec.scala`.

## 6.5 Step 1: build the reference

You need JDK 21. Build both branches before you copy anything, so that you know the toolchain works and what "working" looks like.

```bash
git checkout main && ./gradlew build
```

```bash
git checkout feature/sample-agent-adapter && ./gradlew build
```

- `main` runs 652 specs, and the feature branch 19 more once `main` is merged into it. All pass.
- If the laptop cannot reach Maven Central, ask the human which repository mirror to use. Do not turn off any verification.

Then run the sample once and open the report it names in its last log line:

```bash
./gradlew :sample-agent:replay -Preplay.agent=sample -Preplay.from=2026112720 -Preplay.to=2026112722 -Preplay.mock.runsPerHour=600
```

This uses the stand-in warehouse and made-up data. It writes packs and results under `~/replay-data`, and the report under `sample-agent/build/reports/replay/`.

## 6.6 Step 2: learn the main repository

Find these things first, and write them down as a table "reference → main repository". Show the table to the human before you copy anything.

| Find | Why |
|---|---|
| How modules are declared, how library versions are managed, how ScalaTest is run, which formatter runs, where the ArchUnit rules are | The framework becomes one module that follows these |
| The real engine types for `TaskInputMapper`, `TaskHandler`, `TaskOutputMapper` and `TaskOutcome`: package, signatures, effect type, retries, request context | They replace the stand-ins, in one file |
| The project logging helper | `ReplayLogger` must write through it, and `SessionLog` must listen to it |
| The package of the Guice annotations in use (`com.google.inject`, `javax.inject` or `jakarta.inject`) | The framework uses `com.google.inject` |
| The agent to migrate: its input mapper, handler and output mapper, its production Guice module, its state type and the JSON codec of that state | The adapter names them |
| The agent's downstream boundaries: every `*Client`, `*Proxy` and `*Repository` it can reach | Each one needs a fake |
| The production time zone | Replay refuses to run in any other zone |

Do not connect to the warehouse in this step.

## 6.7 Step 3 (phase A): carry the framework in

1. **Create one module** for the framework, named by the main repository's conventions. Copy `replay-framework/src` into it: main sources, resources and specs. Copy `gradle/replay-tasks.gradle.kts` to where the main repository keeps shared build scripts. Do not copy the root build files, the Gradle wrapper, the version catalog or the `engine-standin` module.

2. **Declare the libraries.** Use the main repository's version of a library when it already has one.

   | Library | Scope | Note |
   |---|---|---|
   | Scala 2.13 standard library, Cats core, Circe (core, generic, parser), Guice, Typesafe Config | main | Cats core only. Effects are `scala.concurrent.Future` |
   | `org.jacoco:org.jacoco.core` | main | Merges and analyses coverage. It brings ASM, which `GeneratedCodeScanner` uses directly |
   | `org.jacoco:org.jacoco.agent`, classifier `runtime` | runtime only | The agent jar. It only has to be on the classpath: the framework finds it there and starts every replay worker with it |
   | A MySQL-protocol JDBC driver | runtime only | The reference uses `com.mysql:mysql-connector-j` without its protobuf dependency |
   | ScalaTest, Mockito, `circe-literal` | test | |

   An agent module gets the framework on its test or test-fixtures classpath only, never on a production classpath.

3. **Swap the engine types.** Change `wiring/EngineWiring.scala` and nothing else: its imports, and `runTask` if the effect type, the retries or the request context differ. After the change, search the module: `EngineWiring` must still be the only file that imports an engine type.

4. **Point the logging at the project helper.** Change `logging/ReplayLogger.scala`. Keep its refusal to log a `NoPrint` value. Change `logging/SessionLog.scala` with it: it listens on `java.util.logging` to write every line of a session to `console.log`, and it turns the console handlers off while the live panel has the terminal. With another logging helper it must get the lines from there, and silence the console of that helper. Some specs read what was logged. They listen on `java.util.logging`: the helper `replay/TestLog.scala` in the test sources, and `ReplayLoggerSpec`, `ReplayProbeCommandSpec` and `SessionLogSpec` on their own. Change these four with the helper.

5. **Swap the Guice annotation imports** if the main repository uses another package.

6. **Set the test JVM** of this module as the reference does: time zone `UTC` (`-Duser.timezone=UTC`), no heap dumps (`-XX:-HeapDumpOnOutOfMemoryError`), 1 GB heap. `PrechecksSpec` fails in another time zone, and when heap dumps are switched on. Leave `replay.productionZone = "UTC"` in `reference.conf`: the real zone is set per agent, in phase B.

7. **Run the formatter and the specs.** All 652 specs must pass. Three things they need from the machine:
   - `git` on the path: `GitWorkTreesSpec` cancels itself without it.
   - Real worker JVMs and a few seconds of real time: `ReplaySyncCommandSpec` and `ReplayCommandSpec` each have one case that watches the progress lines of a paced pull (R16). Together they take about 15 seconds.
   - Mockito 5, or `mockito-inline` with Mockito 4: `BootstrapSpec` mocks constructors.

8. **Run ArchUnit and report what it finds.** Expected findings:
   - `Bootstrap`, the `main` objects and `AdapterRegistry` are not created by Guice, because they run before the injector exists.
   - Two files that hold only interfaces have no spec (section 6.10).

   Fix a finding that is a name, an import or an annotation. Report a finding that asks for another structure.

9. **Do not improve the code while you port it.** No renames, no refactors, no new features. The port must be easy to compare with the reference.

**Phase A is done when** the module builds, the 652 specs pass, and you have reported the formatter and ArchUnit state and every file you changed against the reference.

## 6.8 Step 4 (phase B): plug the real agent in

Follow the commit "Plug the sample agent into the replay framework". Everything goes into the agent module's test source set (or test fixtures). The agent's production code does not change.

1. **Build file of the agent's module.** Add the framework as a test dependency, apply the shared script that adds the seven replay tasks, and set the Gradle property `replayZone` to the production time zone.

2. **The adapter**: one class that implements `ReplayAdapter` (`adapter/ReplayAdapter.scala`). The sample is `SampleReplayAdapter.scala`.

   | Member | What to give |
   |---|---|
   | `name` | The name people pass as `-Preplay.agent=<name>` |
   | `dataConfig` | How the task rows name the agent, the state ids that select a run, all state ids the agent knows, how the dependency table spells the agent. `needsSubjectId` stays `false` unless the state cannot be built without it (S2) |
   | `productionModule` | The agent's real production Guice module, unchanged (R4) |
   | `taskPath` | The classes of the input mapper, handler and output mapper, the input and output types, the maximum number of retries |
   | `stateCodec` | `decode` builds the engine state from the recorded INPUT rows. `encode` gives one JSON state per work item. It must keep the whole state, unknown fields included, or every run shows a difference |
   | `requestContext` | The context the handler needs, built from the recorded run |
   | `boundaryFakes` | One pair per downstream boundary (step 3) |
   | `coverageScope` | The packages of the new path, plus named helper classes. An entry that matches no class is refused |
   | `fixedSettings` | `replay.productionZone`, and any limit this agent needs |
   | `comparisonRules`, `callOrderMarks`, `outOfScope` | Start empty. Add them later from what the first reports show, as proposals (rule 7) |
   | `reportAllowlist` | Start empty. A report then shows the type and length of a value, never the value (S2) |

3. **The fakes**: one class per boundary interface. A fake injects `CurrentRecording` and answers every method with `answerAs[T](dependency = ..., method = ..., request = ...)`. The sample is `Fakes.scala`.
   - The dependency name, the method name and the request JSON must be exactly what production records. Find them in the code of the main repository that writes the recording, or ask the human. Do not guess, and do not read production data to find out.
   - You do not have to find the boundaries by hand. The start-up audit walks the dependency graph and refuses to start with the name of every boundary that has no fake.

4. **Register the adapter**: one line with its class name in `META-INF/services/replay.adapter.ReplayAdapter`, in the test resources.

5. **Made-up recordings for the stand-in warehouse.** Write a `SyntheticAgent` for this agent (`mock/SyntheticAgent.scala`) and register it in `META-INF/services/replay.mock.SyntheticAgent`. It invents an input and says what the legacy agent would have recorded for it. Start with one scenario that must be a Match. The sample is `synthetic/SampleSyntheticAgent.scala`. All of its data must be made up.

6. **Replay one made-up hour**, with the stand-in warehouse:

   ```bash
   ./gradlew :<agent-module>:replay -Preplay.agent=<name> -Preplay.from=2026112720 -Preplay.to=2026112721 -Preplay.mock.runsPerHour=300
   ```

   The tool refuses to start until the set-up is right, and each refusal names what is wrong:

   | Refusal | What to do |
   |---|---|
   | A boundary type has no fake | Add the fake and its pair in `boundaryFakes` |
   | A coverage scope entry matches no class | Fix the package or class name |
   | A rule or allowlist pattern is too wide | Name a key inside the state or the call |
   | The JVM runs in another time zone | Set `replayZone` and `replay.productionZone` to the same zone |
   | The data root, or the report folder, is inside the git work tree | Keep the data root outside the repository. The report folder must be one that git ignores |

7. **An end-to-end spec** for the agent, after `SampleReplayEndToEndSpec.scala`: it replays one made-up hour and checks the report against what the synthetic agent planted. The test JVM of the agent's module must run in the production time zone.

**Phase B is done when** that spec passes, the report of a made-up hour opens in a browser, and the human has read the adapter and the fakes.

## 6.9 Step 5 (phase C): the real warehouse

The human approves every command in this phase before it runs (rule 4). The human sets `REPLAY_WAREHOUSE_USER` and `REPLAY_WAREHOUSE_PASSWORD` in their own shell.

1. **Check the SQL before any contact.** Read `repository/JdbcWarehouseRepository.scala`: three statements. Compare them with the real schema and dialect. The schema in [0-requirements.md, section 3.2](0-requirements.md#32-representative-schema) is only representative.
   - Table names are settings: `replay.warehouse.taskTable` and `replay.warehouse.callTable`.
   - `datadate` is bound as text, and timestamps are read in the production zone.
   - Row streaming (`replay.warehouse.streamRows`) depends on the driver.
   - Change only this file and its spec, and say what you changed.

2. **Probe one busy hour.** It counts the runs of the hour and reads a few batches:

   ```bash
   ./gradlew :<agent-module>:replayProbe -Preplay.agent=<name> -Preplay.hour=<yyyyMMddHH> -Preplay.source=jdbc -Preplay.warehouse.url=jdbc:mysql://<host>:<port>/<database>
   ```

   The URL must not hold a login. The result is the fixed cost and the cost per run of a query, and the batch size that pays off.

3. **Plan one hour, then replay it.** First with `-Preplay.dryRun=true`, which prints the hours to pull and the size estimate. Then for real. In the report's Resources view, check the chart "Largest heap of a worker": if it climbs toward 1 GB during the sync, row streaming is not working.

4. **Read the report with the human**, group by group. Section 4.9 of [4-code-design.md](4-code-design.md#49-moving-the-code-into-the-real-repository) lists what usually shows up first: states that do not round-trip, clocks and generated ids, the order of work items, a production module that connects at start-up.

5. **Grow slowly.** One day next, and read the real compression ratio from the log. Then the full window. The first full pull takes hours: use `replaySync`, which can be resumed.

## 6.10 What the reference has not proven

Do not assume more than this.

- **The JDBC source has never run against a real warehouse.** Its SQL is checked by specs only.
- **Two files have no spec:** `source/RunSource.scala` and `repository/WarehouseRepository.scala` hold only interfaces. Every other source file of the framework has a spec of its own.
- **A few weak points are known and not fixed.** They are at the end of section 4.11 of [4-code-design.md](4-code-design.md#411-defects-that-the-specs-found). Do not fix them while you port (section 6.7, step 9): report the ones that block you.
- **The pull speeds come from a model** of the warehouse, not from a measurement of this design.
- **The code rules were followed by hand.** ArchUnit has never run on this code.
- **Some parts are only designed**, see "Still only designed" in section 4.8 of [4-code-design.md](4-code-design.md#48-what-is-built-and-what-is-only-designed).

## 6.11 What to report after each phase

Keep every report free of recorded data (rule 1).

1. What you changed: the files, and for each file that differs from the reference, why.
2. What you ran, and the result: the build, the number of specs that passed and failed, the formatter, ArchUnit.
3. Where the main repository forced you to differ from the reference.
4. What is open: every question for the human, and everything you stopped on.

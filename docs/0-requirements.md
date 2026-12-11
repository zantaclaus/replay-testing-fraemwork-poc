# 0. Requirements

This document states what the replay framework must do, and the rules its code must follow.

- Each requirement has an id: **R** (functional), **N** (non-functional), **S** (security and data handling), **C** (constraint).
- Code comments and the other documents cite these ids, for example `// S1: ...`. An id never changes its meaning. A new requirement gets a new id.
- How each requirement is met: [2-architecture.md, section 2.16](2-architecture.md#216-how-each-requirement-is-met).
- What is built and what is not yet: [4-code-design.md, section 4.8](4-code-design.md#48-what-is-built-and-what-is-only-designed).

Everything here is a generic workflow task. No business context is needed.

## 1. Context

- **The engine:** a workflow engine runs tasks through agents. Each task run takes an input, may call several downstream services, and writes an output state for one or more work items.
- **The migration:** a legacy agent is being rewritten as a new task-handler path: `input mapper -> task handler -> output mapper`.
- **What is recorded:** production records every run of the legacy agent in an analytic SQL warehouse:
  - the input and output rows
  - every downstream call, with its request, response or error
- **What replay does:** it feeds those recorded runs into the new path, answers every downstream call from the recording, and compares the new output with the recorded output.

Three words are used in one meaning only, here and in all other documents:

| Word | Meaning |
|---|---|
| **Recorded run** | One task run of the legacy agent, as production recorded it. Identified by `run_id`. |
| **Session** | One execution of the replay tool over a time window. |
| **Hour** | One clock hour in the production time zone. It is the unit of work. |

## 2. Requirements

### 2.1 Functional

1. **R1 Full window:** replay every recorded run in a chosen time window, with no sampling.
   - The target window is **14 days**. The window length is a setting, from 1 hour up to 14 days.
   - With the earlier pipeline (section 5) people replayed 3 to 7 days, only because 14 days took too long (see N1).
2. **R2 One verdict per recorded run, with a reason:**
   - Match.
   - Expected difference: every difference is covered by an approved rule.
   - Mismatch: a difference, or an error in the new path.
   - Couldn't replay: missing data, out of scope, or a replay error such as a timeout or a bad file.
3. **R3 Strict downstream answers:**
   - Every downstream call in the new path is answered only from the recording of that run.
   - A call with no matching recording fails the run and names the missing call.
   - Nothing reaches a real service.
4. **R4 Production wiring:** the new path runs with its production dependency wiring. Only boundary types (downstream clients) are replaced by fakes. A boundary with no fake fails the run.
5. **R5 Comparison:**
   - Whole-state JSON diff per work item, against the recorded output.
   - Downstream calls compared as a multiset (extra, missing, changed), with optional order checks for named pairs.
   - A comparison rule has an id, a path pattern, a kind (ignore, expected difference, presence only, masked value), a reason and a status.
   - A rule that hides a whole state or a whole call is refused.
6. **R6 Coverage:**
   - Measure which lines of the new path's code (a scope that the adapter declares) any replayed run reached.
   - Produce a gap list of lines never run and lines only partly run, with compiler-generated noise filtered.
   - Show the source of the scope with every line marked as covered, partly run or never run.
   - A scope entry that matches nothing is an error.
7. **R7 Coverage verdict:** state "covered" or "not covered" only for a full session of at least 3 days, all hours done, an error share of at most 1%, and coverage measured. Otherwise say "no verdict" and why.
8. **R8 Report:**
   - a machine-readable report (versioned JSON) and a human one (Markdown, plus self-contained HTML with no network use)
   - runs that are not a Match grouped by reason, with filters
   - a command that reproduces one run locally
   - rule hits and unused rules
   - the coverage result
9. **R9 Reproduce one run:** fetch a few recorded runs by id and replay them locally, for debugging a fix. Compare the results of two sessions.
10. **R10 Reusable for more agents:** a new agent plugs in through a small adapter (section 4), with no framework change.
11. **R11 Resume:**
    - A stopped or failed session can continue, redoing only unfinished work.
    - Resume is refused if the code under test changed since the session started (a code fingerprint).
12. **R12 Isolation:** one broken unit of work (for example out of memory, or a bad file) fails alone and does not stop the rest.
13. **R13 Resource evidence:** record heap, process memory and disk use over time and show them in the report, so a later change can be compared on cost as well as speed.
14. **R14 Pre-checks:** before pulling any data, check that every requested hour has data and that there is enough free disk.
15. **R15 Cleanup:** raw data is deleted as soon as it is no longer needed, whatever the outcome, and on interrupt. Old results are cleaned after 7 days or on request.
16. **R16 Live progress:** while a session pulls or replays, the console shows that it moves, how far it is, and when something is wrong.
    - **How often:** progress lines at least every 30 seconds while an hour is pulled or replayed, and the first ones within 10 seconds. The interval is one setting. The pre-check reports in the same way while it counts.
    - **The pull:** hours pulled of the hours to pull, runs pulled of the runs that the pre-check counted, bytes received, the speed in runs and in MB per second, an estimate of the time left, and each hour in flight with its share.
    - **The replay:** when no pull is left, the same for the replay: hours and runs replayed of the total, the speed, and an estimate of the time left.
    - **Slow and stalled:** an hour that runs at under half the usual speed is marked slow. An hour with no new data for longer than a limit (default 2 minutes) is reported as stalled, with the time it has been silent. The tool reports it and does not stop it. The limit is a setting.
    - **Whole lines:** unless the engineer asks for the live panel, every update on the console of a session is a complete line. Nothing is drawn again in place, so the output reads the same in a terminal, under Gradle and in a file.
    - **A live panel:** the same numbers on one screen that is drawn again in place, on the terminal of the session. A session that is started with `./gradlew -q --console=plain` draws it by itself, every second. There is no second command to start. The lines of the session then go to a file in its folder, and the result lines are printed under the last screen.
    - **The lines are kept:** every session writes the lines of its console to a file in its folder, with the panel and without it.
    - **Counts only:** a progress line holds counts, sizes, times, speeds, hour keys and fixed words. Never a payload, a run id, or a text that comes from recorded data or from an error of the warehouse (S2).
    - **No extra load:** the progress is made from the rows that the pull receives anyway and from the counts of the pre-check. It adds no warehouse query (N2).

### 2.2 Non-functional

1. **N1 Speed:** a 14-day window in a practical time on one developer laptop.
   - The earlier pipeline was projected at about 6.5 h for 7 days and about 13 h for 14 days. That is too long for an engineer to run locally.
   - The design states what it achieves for 7 and 14 days, what it needs to get there, and its reasoning against the source model in section 3.3. See [2-architecture.md, section 2.9](2-architecture.md#29-speed-n1).
   - Reading the full 14 days (about 1 to 2 TB) again for every code change is not acceptable. A design that reads the data once and replays it many times must still meet S1 (local only) and N4 (bounded disk), or explain the trade-off.
2. **N2 Warehouse load:** at most 4 concurrent queries against the warehouse, until its owners agree to more. The cap is one setting.
3. **N3 Memory:** each JVM stays within a 1 GB heap. No step may need the whole window in memory.
4. **N4 Disk:** peak disk stays bounded by the units in progress, not by the window.
   - A 7-day window (about 712 GB) or a 14-day window (about 1 to 2 TB) never sits on disk in full.
   - A local store is allowed only when it is bounded and its size is stated.
5. **N5 Time zone:** every session runs in the production time zone. A session in any other zone is refused.
6. **N6 Run time limit:** each replayed run has a time limit (default 2 s). A timeout names the last downstream call made.
7. **N7 Exit codes:** the tool fails only on I/O, setup or fatal errors, never because of mismatches. These cases have distinct exit codes.

### 2.3 Security and data handling

1. **S1 Data stays local:** recorded data and replay results stay on the developer's laptop, outside any git work tree. Never in the repository, CI artifacts, logs, chat or a published page.
   - Refuse a data root inside a git work tree.
   - A report holds no recorded payload (see S2). It may be written next to the code, in a folder that git ignores. Refuse a report folder that git would commit.
2. **S2 Personal-identifier columns:** keep them only where the loader needs them, wrap them in a no-print type that refuses logging, and let only the fields of an allowlist into reports.
3. **S3 Credentials:** the warehouse login comes only from environment variables. Never from command-line options, files or URLs. Refuse any option whose name looks like a secret.
4. **S4 No heap dumps:** memory evidence comes from JVM metrics and process RSS only.
5. **S5 Synthetic test data:** tests and benchmarks use made-up data only.

## 3. Data source

### 3.1 Access

An analytic columnar SQL warehouse, reached over the MySQL wire protocol via JDBC with a personal read-only login.

Tests and benchmarks never reach the warehouse (S5). So all access is behind one interface, and the framework comes with:

- a synthetic data generator
- a local stand-in source with the same shape, for tests and benchmarks

### 3.2 Representative schema

Both tables are partitioned by `datadate` (yyyyMMdd) and `hour` (0-23) in the production time zone. Every query must filter both.

**Task rows:** one INPUT row and one OUTPUT row per work item per run.

| column | type | note |
|---|---|---|
| `run_id` | string | one task run |
| `work_item_id` | long | |
| `agent_name` | string | |
| `state_id` | int | the step in the workflow |
| `kind` | string | INPUT or OUTPUT |
| `payload` | JSON text | the state: avg 54 KB, P99 221 KB, max 2.5 MB |
| `subject_id` | long | personal identifier, see S2 |
| `tenant_id` | int | |
| `created_at` | timestamp | |
| `datadate`, `hour` | partition | |

**Dependency call rows:** one row per downstream call.

| column | type | note |
|---|---|---|
| `run_id` | string | joins to the task rows |
| `agent_name` | string | may differ in case from the task rows |
| `dependency` | string | |
| `method` | string | |
| `request` | JSON text | values may be masked at the source |
| `response` | JSON text | |
| `error` | text | null when the call succeeded |
| `created_at` | timestamp | |
| `datadate`, `hour` | partition | |

### 3.3 Observed source behaviour

These numbers model the source. The stand-in source reproduces them.

- **Run selection:** a run belongs to the hour of its first INPUT row at a selecting state id. Its rows and calls can spill into the hour before and the hour after.
- **Volume:**
  - **Runs:** about 20k to 22k runs per busy hour; 8 hours = about 168k runs; 14 days = an estimated 5 to 7 million runs.
  - **State size** (task-row table, measured over 7 days at full traffic, all agents): an average record of 54 KB, P99 221 KB, max 2.5 MB. A small sample put one run at about 270 KB in total, mostly state JSON.
  - **Bytes per hour:** about 4.2 to 4.6 GB on average, with a peak of about 7.5 GB. The busiest hour is late evening in the production time zone.
  - **Bytes per window:** one day about 102 GB; 7 days about 712 GB (measured); 14 days an estimated 1 to 2 TB.
- **Batched pulls by run id:** with 500 runs per query, a batch takes a median of 7.5 to 10.4 s and at worst about 35 s. A 250-run batch is about 2x slower per run.
- **Concurrency:** 1, 2 and 4 concurrent pull streams give about 48, 68 and 92 runs/s in total.
- **Drift:** speed varies 2-4x by time of day. Office hours are slowest.
- **Other limits:** wire compression gave no gain. Server-side ORDER BY is expensive, so sort locally.
- **Replay cost:** replaying one run is cheap, with p99 about 1 ms. Pulling dominates, at about 70% of the time per hour of data.

## 4. Adapter contract (what a new agent provides)

An agent plugs in through an adapter. The adapter lets the agent declare:

1. a name, and a data config: agent name, the state ids that select runs, all known state ids, and how the dependency table spells the agent
2. its production dependency-injection module
3. its input and output types, and max retries
4. how to build the handler input and the request context from a recorded run
5. its boundary fakes, keyed by interface type and built from the run's recorded calls
6. its coverage scope: packages plus named helper classes
7. optionally: comparison rules, call-order marks, fixed settings, and a rule that marks a run out of scope

Registration is one line (via `java.util.ServiceLoader`). The adapter is picked by a command-line option.

The contract in code is `ReplayAdapter` in `replay-framework/src/main/scala/replay/adapter/ReplayAdapter.scala`.

### Engine types to code against

The real engine types are not part of this repository. The framework is written against these stand-ins, in one package `replay.engine`, and uses them only through a single wiring class, so that the real types can be swapped in:

```scala
sealed trait TaskOutcome
object TaskOutcome {
  final case class Proceed(message: String) extends TaskOutcome
  final case class Retry(message: String)   extends TaskOutcome
  final case class Fail(message: String)    extends TaskOutcome
  final case class Stop(message: String)    extends TaskOutcome
}

trait TaskInputMapper[S, I]  { def toInput(state: S): I }
trait TaskHandler[F[_], I, O] { def handle(input: I): F[(TaskOutcome, Option[O])] }
trait TaskOutputMapper[S, O] { def applyOutput(state: S, output: O): S }
```

One sample agent on these stand-ins, with 2 or 3 fake downstream clients, proves the adapter contract end to end.

## 5. The earlier pipeline (reference only)

The pipeline that existed before this framework. Its features are listed for reference: the framework may keep, change or drop any of them, as long as the requirements hold. Each change has a reason, see [3-decisions.md](3-decisions.md#where-this-design-differs-from-the-current-system).

A **chunk** in this section is one hour of data. This framework calls it an hour.

- **Stages per one-hour chunk:** fetch (warehouse to local JSONL batch files plus a manifest written last), replay (to `results.jsonl` plus a coverage exec file), report (chunk summary), then delete the raw data.
- **After all chunks:** a coverage merge (JaCoCo) and a run merge (JSON, Markdown and HTML reports, plus a gap list).
- **Processes:** a Gradle task starts a scheduler JVM, which starts one child JVM per chunk step (fetch, replay with the JaCoCo agent, report). Up to 4 chunks run at once, and 4 is a hard cap.
- **Modes:** full (whole days, at least 3) and debug (named hours, with an optional minute window).
- **Fetch:** 500 run ids per `IN (...)` query, one after another on one connection per chunk, written batch by batch. Only the needed columns are kept.
- **Replay:**
  - production wiring with only boundaries faked
  - a strict recorded-call matcher (first unused call with the same dependency and method, and the same JSON keys; masked values match anything)
  - a 2 s limit per run
- **Resume:** resume reruns only the unfinished chunks, from their fetch. Rerun repeats one chunk. The fingerprint is SHA-256 over the replay runtime classpath.
- **Pre-checks:** data in every hour, and free disk of at least parallel x the largest chunk, plus 20%.
- **Reports:** versioned JSON, Markdown, and self-contained HTML with mismatch groups, filters, paging, at most 1,000 run ids per group, reproduce commands, and rule hits and unused rules.
- **Resource sampling:**
  - each child JVM's heap every 2 s
  - every 5 s: the scheduler heap, the summed RSS of all JVMs and the run-folder disk use
  - 4 SVG charts of about 600 points each, with lines broken at gaps
- **Commands:** `replay` (full pipeline, with resume and rerun), `replayFetch` (one chunk or by run ids, with `batchSize`, `dryRun` and size limits), `replayRun`, `replayReport`, `replayCoverage`, `replayCompare` and `replayClean`. All options are `-Preplay.<name>=...`.
- **Results:**
  - 8 hours at 4 parallel took 18m37s, about 2x faster than serial.
  - Fetch took 332-537 s per chunk, replay about 100 s, and the report under 1 s.
  - Peak summed RSS was about 1.4 GB, and peak disk was about 4.6 GB per running chunk.
- **Known weak spots:**
  - The pull dominates the run time.
  - The parallel cap sits in code.
  - The batch size is not exposed on the full pipeline.
  - The build plugin was written in Kotlin, which C1 does not allow.

## 6. Constraints

The code follows the rules of the repository it will live in.

### 6.1 Language and build

1. **C1 Language:** Scala 2.13 only, for all source and test code. No Kotlin, Java or Groovy source. Gradle build scripts may use the Kotlin DSL (`build.gradle.kts`) for configuration only. Plugin logic goes in Scala, not in a buildSrc Kotlin source.
2. **C2 Build:** Gradle with the wrapper (`./gradlew`), on JDK 21.
   - One Gradle module for the framework.
   - The sample agent lives in a separate module that depends on it.
   - The framework is used by agent modules through their test or test-fixture classpath, never by production code.
3. **C3 Libraries:** use only these. Anything else needs a stated reason, see [3-decisions.md](3-decisions.md#libraries-the-framework-adds).
   - the Scala 2.13 standard library
   - Cats core only (effects use `scala.concurrent.Future`, not Cats Effect)
   - Circe (JSON)
   - Doobie or plain JDBC
   - a MySQL-protocol JDBC driver
   - Google Guice (DI)
   - Typesafe Config (HOCON)
   - ScalaTest and Mockito
   - JaCoCo (the Gradle built-in plugin and agent)

   No charting, HTML templating or database libraries beyond these. An embedded database for the stand-in source would need a reason too.
4. **C4 Formatting:** Scalafmt, with a max line length of 120 and the Scala 2.13 dialect.

### 6.2 Code rules

The main repository enforces these with ArchUnit.

1. **Dependency injection:**
   - Every non-model class is created by Guice with `@Inject`.
   - `*Repository`, `*Proxy` and `*Client` classes are `@Singleton` and implement an interface.
   - Never use `new` for a dependency.
2. **Packages:**
   - `*Proxy` classes go in a `proxy` package and `*Repository` classes in a `repository` package.
   - There are no package cycles.
   - Model packages depend only on the standard library and JSON codecs.
3. **Errors:** use `Either[Error, A]` (with `EitherT` over `Future`) for expected failures. Don't throw for control flow, and never throw `java.lang.Error` inside a `Future`.
4. **Style:**
   - Use named arguments when a call passes more than one argument.
   - Import at the top of the file, with no inline fully-qualified names; rename on a clash.
   - Positive if-conditions and boolean names (no `if (!x)`, no `isNotX`).
   - No braces around single-expression if/else branches.
   - One field per line in multi-field case classes.
   - Comments only to explain why. Use the narrowest visibility that works.
   - Use the full type name for injected dependencies.
   - Log through the project logging helper, never `println`. Never log a no-print value.
5. **Tests:**
   - ScalaTest `AsyncWordSpec` (or `AnyWordSpec` for pure code), named `*Spec`, one spec per class.
   - Mockito spy, `doReturn` and argument captors; never subclass for test doubles.
   - Assert on whole objects.
   - For failures, assert the type and message.
   - Synthetic data only.

Where the code does not follow a rule yet: [4-code-design.md, section 4.10](4-code-design.md#410-known-deviations-from-the-code-rules).

### 6.3 Interfaces that are swapped in the main repository

1. **Engine types:** the stand-ins in section 4, used only through one wiring class.
2. **Data source:** one interface for "count runs in an hour", "fetch runs in batches" and "fetch runs by id". The JDBC implementation reads its login from 2 environment variables.
3. **Entry points:** each command is a `main` class that Gradle tasks call with `-Preplay.<name>=...` options. Options and exit codes stay stable and documented.

## 7. What comes with the framework

1. **A design:**
   - the architecture, with stages, process model, data flow, storage and parallelism: [2-architecture.md](2-architecture.md)
   - how each requirement R1-R16, N1-N7 and S1-S5 is met: [2-architecture.md, section 2.16](2-architecture.md#216-how-each-requirement-is-met)
   - the main choices, each with 2 to 4 options considered, pros and cons, and the decision: [3-decisions.md](3-decisions.md)
2. **The code:** the framework module, the sample agent module, and the Gradle tasks, built by `./gradlew build` and formatted by `./gradlew spotlessApply`.
3. **Specs:** a spec for every class, and an end-to-end spec that replays a synthetic hour and checks the report.
4. **A benchmark:** [4-code-design.md, section 4.7](4-code-design.md#47-measurements)
   - a synthetic 1-hour and 8-hour session against the stand-in source
   - wall time, peak heap, RSS and disk
   - a projection for 7 days against the source model in section 3.3
5. **A mapping note:** what must change to move the code into the main repository (the engine-type swap, the data-source wiring, the Gradle task names) and what is expected to break: [4-code-design.md, section 4.9](4-code-design.md#49-moving-the-code-into-the-real-repository).
6. **A comparison:** where the design differs from section 5 and why: [3-decisions.md](3-decisions.md#where-this-design-differs-from-the-current-system).

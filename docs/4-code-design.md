# 4. Code design

This document describes the code in this repository: how it is laid out, how to read it, how to run the mock environment, what is built and what is still only designed.

## 4.1 How the code stays easy to read

These are the rules the code follows. They matter more than any single class.

1. **One word, one meaning.** The glossary in [1-user-journey.md](1-user-journey.md#11-words-we-use) is used in class names, file names, log lines and the report. A "recorded run" is never called a "task", a "session" is never called a "run".
2. **Packages follow the data flow.** A package is one stage or one concept. Dependencies point one way, so the package list can be read top to bottom (section 4.3).
3. **One class, one job, one public entry.** `HourSync.wholeHour`, `HourReplay.run`, `RunReplayer.replay`, `RuleEngine.judge`, `VerdictDecider.decide`. No file is longer than about 200 lines.
4. **Pure in the middle, effects at the edges.** Comparing, rules and verdicts are pure functions over model types. Files, processes and the warehouse live in `store`, `session` and `source`.
5. **Errors are values.** Expected failures are `Either[ReplayError, A]` (or `EitherT` over `Future`). A `ReplayError` carries its exit code, so the kind of failure decides the exit code in exactly one place.
6. **Files on disk are readable.** JSON, JSON lines and gzip only. A person with `gunzip` and `jq` can check every step without the tool.
7. **Comments say why.** What the code does is in the names. A comment explains a reason, a constraint or a requirement id (for example `// R15: ...`).
8. **Every limit is one setting.** All of them are in `reference.conf` with a comment, and in `ReplaySettings` as one field each.

## 4.2 Modules

```
engine-standin     stand-ins for the engine types (package replay.engine). Delete it when moving to the real repository.
replay-framework   the framework: one Gradle module, used by agent modules on their test classpath only.
sample-agent       src/main: a small agent on the engine types, with three downstream clients.
                   src/test: its replay adapter, its fakes, the synthetic legacy data, the specs.
```

The Gradle scripts only configure. The replay tasks are plain `JavaExec` tasks that start a Scala `main` class (constraint C1). They are declared once, in `gradle/replay-tasks.gradle.kts`, and an agent module applies that script.

## 4.3 Packages of the framework

Each package may use only the packages above it in this list.

| Package | What lives there | Start reading at |
|---|---|---|
| `replay.model` | Pure data: `HourId`, `RecordedRun`, `Verdict`, `Difference`, `ComparisonRule`, `RunResult`, `UnitSummary`, `UnitProgress`, `ReplayError`, `NoPrint` | `RecordedRun`, `Verdict` |
| `replay.logging` | The logging helper. It refuses `NoPrint` values. And the file of the lines of a session, `console.log`, which also keeps the console silent while the live panel has the terminal (R16) | `ReplayLogger` |
| `replay.config` | Options from the command line, settings from HOCON | `ReplaySettings` |
| `replay.adapter` | **The contract a new agent implements** | `ReplayAdapter` |
| `replay.wiring` | **The only class that touches the engine types** | `EngineWiring` |
| `replay.recording` | Strict downstream answers: the current run's recording, the matcher, the call ledger | `CurrentRecording` |
| `replay.compare` | JSON diff, path patterns, rules, call comparison, verdict | `VerdictDecider` |
| `replay.repository` | The real warehouse over JDBC: three queries, and the login from the environment | `WarehouseRepository` |
| `replay.source` | **The one interface to recorded data**, and the warehouse source built on the repository | `RunSource` |
| `replay.mock` | The stand-in warehouse and the source model | `SyntheticRunSource` |
| `replay.store` | Packs on disk: layout, writer, reader, manifest, and the janitor that cleans and evicts | `DataLayout` |
| `replay.progress` | Live progress (R16): the progress file that a worker writes, its reader, the numbers of a stage (speed, time left, slow and stalled hours), the text of the lines, and the live panel: its screen, the characters that draw it in place, and the writer that puts them on the terminal | `ProgressView` |
| `replay.sync` | The sync step of one hour: rows to a pack | `HourSync` |
| `replay.replayer` | The replay step: production wiring, one run, one hour | `RunReplayer` |
| `replay.coverage` | Coverage: the agent on the workers, the scope, the state of every line without compiler noise, the source text, the verdict | `CoverageAnalyzer` |
| `replay.report` | Report model, builder, resource series, JSON, Markdown and HTML writers | `Report` |
| `replay.session` | Scheduler, worker JVMs, session state, code fingerprint, resource sampling, the timer that prints the progress, comparing two sessions | `Scheduler` |
| `replay.precheck` | Everything that is refused before any data is pulled, and the question to git whether a folder is ignored | `Prechecks` |
| `replay.cli` | Commands and `main` classes | `ReplayCommand` |

Where do I look when...

| Question | File |
|---|---|
| A run got the wrong verdict | `replayer/RunReplayer.scala`, then `compare/VerdictDecider.scala` |
| A downstream call was answered wrongly | `recording/CallMatcher.scala` |
| A rule did not apply | `compare/PathPattern.scala`, `compare/RuleEngine.scala` |
| The pack looks wrong | `sync/PackAssembler.scala`, `store/PackReader.scala` |
| An hour failed or hangs | `session/Scheduler.scala`, `session/WorkerLauncher.scala`, and `units/<hour>/*.log` in the session folder |
| A progress line shows a wrong number | `progress/ProgressView.scala`, and `units/<hour>/<step>-progress.json` in the session folder |
| A progress line reads wrong | `progress/ProgressLines.scala` |
| The live panel shows something wrong | `progress/ProgressPanel.scala` for the screen, and `sessions/<session>/console.log` for the lines that the session wrote under it |
| No panel is drawn, or the screen is broken | `config/ReplayOptions.scala` (`drawsInPlace`), `session/ProgressReporter.scala`, `progress/PanelFrame.scala`. The panel needs `./gradlew -q --console=plain` and a terminal of 110 columns |
| A line is missing in `console.log`, or the console stays silent | `logging/SessionLog.scala` |
| No progress line comes, or an hour is called stalled | `session/ProgressReporter.scala`, `progress/WorkerProgress.scala`, and the settings `replay.progress.*` |
| The tool refused to start | `precheck/Prechecks.scala`, `config/ReplayOptions.scala` |
| I need another option or limit | `resources/reference.conf`, `config/ReplaySettings.scala` |
| The report should show something else | `report/ReportBuilder.scala`, `resources/replay-report-template.html` |
| Two sessions disagree | `session/SessionComparer.scala` |
| A coverage gap looks wrong | `coverage/CoverageAnalyzer.scala`, `coverage/GeneratedCodeScanner.scala` |
| The report shows no source for a file | `coverage/SourceReader.scala`, and the setting `replay.coverage.sourceRoots` |
| The report is not where I expect it | `store/DataLayout.scala`, and the setting `replay.report.root` |
| A warehouse query is wrong or slow | `repository/JdbcWarehouseRepository.scala`, then run `replayProbe` |
| Data was deleted, or was not | `store/Janitor.scala` |

## 4.4 The life of one recorded run, class by class

```
ReplayMain -> Bootstrap                 read options, find the adapter, load settings, build the framework
  ReplayCommand                         the pipeline, top to bottom
    Prechecks.environment               zone, data root, login, rules, production wiring audit, coverage scope
    Janitor.sweep                       old sessions, unused packs, staging of a dead process
    Prechecks.window                    count runs per hour (at most 4 queries), check the disk and the store cap;
                                        a `counting runs` line every 30 s while it counts (R16)
    Janitor.makeRoom                    evict older hours when the store would outgrow its cap
    ResourceSampler.start               heap, process memory and disk every 5 s
    Scheduler.run                       two queues: sync (4) and replay (workers)
      ProgressReporter.start            a timer: read the progress files of the running workers, print the progress (R16)
        ProgressReader -> ProgressView -> ProgressLines
        ProgressPanel -> PanelFrame -> PanelTerminal
                                        with -q --console=plain, every second: the same progress as one screen,
                                        drawn in place; the lines then go to console.log only (SessionLog)
      WorkerLauncher.run("sync")        child JVM: UnitWorkerMain
        WorkerProgress.start            sync-progress.json, replaced every 2 s: rows, bytes and runs so far
        HourSync.wholeHour
          RunSource.fetchRuns           WarehouseRunSource (JDBC) or SyntheticRunSource
            PackAssembler               rows -> one line per run, compressed on arrival
              PackWriter                runs.jsonl.gz, runs.idx, manifest.json (last), atomic move into the store
      WorkerLauncher.run("replay")      child JVM: UnitWorkerMain, started with the coverage agent
        WorkerProgress.start            replay-progress.json, replaced every 2 s: runs replayed so far
        HourReplay.run
          PackReader.read               one RecordedRun at a time
          RunReplayer.replay            one run:
            adapter.outOfScope / stateCodec.decode
            CurrentRecording.begin
            EngineWiring.runTask        input mapper -> task handler -> output mapper, in the production wiring
              (fakes) -> CurrentRecording.answerAs -> CallMatcher
            CurrentRecording.end        -> CallLedger
            JsonDiffer + CallComparer   -> differences
            RuleEngine.judge            -> covered, dropped, uncovered
            VerdictDecider.decide       -> verdict and reason
          results.jsonl.gz, unit.json, coverage.exec, replay-heap.csv
    SessionReporter.write
      CoverageAnalyzer.analyze          merge the coverage of all workers: the state of every line, and the gaps
      ResourceReader.read               the series for the charts
      ReportBuilder.build               merge the hours, read the source of the scope (SourceReader)
      ReportWriter.write                report.json, report.md, report.html, gaps.json, next to the code
```

## 4.5 The contracts

### What a new agent writes

One adapter class. The sample is `sample-agent/src/test/scala/sample/agent/replay/SampleReplayAdapter.scala`, on the branch `feature/sample-agent-adapter`.

```scala
trait ReplayAdapter {
  type State                                   // the engine state of one task run

  def name: String                             // picked with -Preplay.agent=<name>
  def dataConfig: DataConfig                   // agent name, state ids, spelling in the dependency table
  def productionModule: Module                 // the production Guice module, used as it is
  def taskPath: TaskPath                       // input mapper, handler, output mapper classes, max retries
  def stateCodec: StateCodec[State]            // recorded INPUT rows -> State, and State -> JSON per work item
  def requestContext(run: RecordedRun): RequestContext
  def boundaryFakes: Seq[BoundaryFake]         // interface -> fake class
  def coverageScope: CoverageScope             // packages and helper classes

  // optional
  def comparisonRules: Seq[ComparisonRule] = Seq.empty
  def callOrderMarks: Seq[CallOrderMark] = Seq.empty
  def fixedSettings: Config = ConfigFactory.empty()
  def outOfScope(run: RecordedRun): Option[String] = None
  def reportAllowlist: Seq[String] = Seq.empty // S2: the only paths whose values a report may show
}
```

One fake per downstream client. A fake only says how a method call looks in the recording:

```scala
class FakeQuotaClient @Inject() (currentRecording: CurrentRecording)(implicit executionContext: ExecutionContext)
    extends QuotaClient {

  override def reserve(request: ReserveRequest): Future[Either[ClientError, Reservation]] =
    currentRecording
      .answerAs[Reservation](dependency = "quota", method = "reserve", request = request.asJson)
      .map(_.left.map(error => ClientError(error.message)))
}
```

One line of registration: the class name in `META-INF/services/replay.adapter.ReplayAdapter`.

### What the organisation plugs in

```scala
trait RunSource {
  def countRuns(hour: HourId): EitherT[Future, ReplayError, Long]
  def fetchRuns(hour: HourId, batchSize: Int, sink: RowSink): EitherT[Future, ReplayError, FetchSummary]
  def fetchRunsById(hour: HourId, runIds: Vector[String], sink: RowSink): EitherT[Future, ReplayError, FetchSummary]
}
```

- A source hands over rows one at a time (`RowSink`), in any order, in the shape of the two tables. It never has to hold a batch in memory.
- The framework groups the rows into recorded runs, so that logic is written once and tested with the stand-in.
- Two sources exist. `SyntheticRunSource` is the stand-in. `WarehouseRunSource` is the real one: it lists the run ids of an hour, then asks `WarehouseRepository` for task rows and call rows batch by batch.
- `JdbcWarehouseRepository` holds the three SQL statements. `EnvWarehouseConnector` reads the login from `REPLAY_WAREHOUSE_USER` and `REPLAY_WAREHOUSE_PASSWORD` and refuses a URL that holds one.
- Switch with `replay.source.kind = jdbc` and `replay.warehouse.url`. Table names are settings.

`EngineWiring` is the single class that imports `replay.engine`. It checks that the adapter's classes implement the engine types, and it runs `input mapper -> handler (with retries) -> output mapper`.

## 4.6 The mock environment

The mock environment is everything needed to run and test the framework with no access to the warehouse or the engine.

| Piece | Where | What it does |
|---|---|---|
| Engine stand-ins | `engine-standin` | The four engine types from [the requirements, section 4](0-requirements.md#engine-types-to-code-against) |
| A test agent of the framework | `replay-framework/src/test/scala/replay/fixture` | A very small agent that prices order lines through one downstream client, with its adapter, its fake and made-up recordings. The framework's own specs replay it, so the framework is tested end to end without the sample agent |
| Stand-in warehouse | `replay.mock.SyntheticRunSource` | Implements `RunSource`. Makes up recorded runs on demand from a seed: no disk, repeatable, any window |
| Source model | `replay.mock.SourceModel` | Makes every query take as long as section 3.3 says: fixed cost, cost per run, contention between streams, drift. The runs of a batch arrive over that time as from a real warehouse: nothing during the fixed cost, then one run after the other. One hour can be held for some seconds, to show a stalled pull (R16) |
| Query cap | `replay.mock.QuerySlots` | Counts concurrent queries across all worker JVMs and **refuses a query above the cap**, like a real resource limit (N2) |
| Payload filler | `replay.mock.Ballast` | Gives states the real size distribution: average 54 KB, long tail up to 2.5 MB |
| Sample agent | `sample-agent/src/main` | A new task-handler path with three downstream clients, and five planted defects |
| Legacy agent | `sample.agent.replay.synthetic.LegacyAgent` | A separate implementation of the old behaviour. It writes what production would have recorded |
| Scenario generator | `SampleSyntheticAgent` | Plants awkward cases and knows the correct verdict of every run it makes |
| Probe | `replayProbe` | Times fetch batches of several sizes and fits the cost model. On the stand-in it finds exactly the model that was set (8.3 s and 4.2 ms per run), so it can be trusted on the real warehouse |

What the generator plants, and what a correct replay must report:

| Planted in the data or the new path | Share of runs | Expected verdict | Reason in the report |
|---|---|---|---|
| Nothing | about 96% | Match | none |
| New path rounds a total half up (approved rule) | about 1.5% | Expected difference | `total-rounding` |
| New path writes no history entry for a rejected item | about 1.1% | Mismatch | `state /history/* missing` |
| As above, and nothing was allocated, so no notification | about 0.4% | Mismatch | `call notifier.notify missing + state /history/* missing` |
| New path makes a stock check the legacy agent never made | 0.4% | Mismatch | `call catalog.checkStock unrecorded` |
| New path fails on negative units | 0.2% | Mismatch | `IllegalArgumentException after catalog.describe` |
| New path waits forever | 0.05% | Couldn't replay | `timeout: after catalog.describe` |
| Run of a test tenant (adapter's out-of-scope rule) | 0.3% | Couldn't replay | `test tenant 999` |
| OUTPUT row missing | 0.3% | Couldn't replay | `OUTPUT row missing` |
| Work item at a state id the adapter does not know | 0.1% | Couldn't replay | `unknown state id 99` |

Also in every synthetic hour:

- rows delivered out of order (calls before task rows)
- slow runs whose OUTPUT rows and calls fall into the next hour's partition
- the agent name in upper case in the dependency table
- a trace id that differs on every call (ignore rule on a call path)
- an account reference masked at the source (`***`)
- quota errors that make the handler retry, so one request has two recorded answers
- an approved rule that is never used, and a proposed rule that "would cover" runs

The end-to-end spec replays a synthetic hour and compares the report with what the generator planted, run by run.

### Useful knobs

| Option | Default | Use |
|---|---|---|
| `-Preplay.mock.runsPerHour` | 21000 | Smaller for quick tries (for example 600) |
| `-Preplay.mock.payloadKb` | 54 | Average state size |
| `-Preplay.mock.seed` | 42 | Another seed, other data |
| `-Preplay.mock.sourceModel.timeScale` | 0 | `1` waits as long as the real warehouse would. `0` does not wait |
| `-Preplay.mock.sourceModel.drift` | 1.0 | `3` simulates office hours |
| `-Preplay.mock.sourceModel.maxConcurrentQueries` | 4 | The cap the stand-in enforces |
| `-Preplay.mock.sourceModel.stallHour` | none | The hour (`yyyyMMddHH`) that stops sending rows for a while, to see a stalled pull |
| `-Preplay.mock.sourceModel.stallAfterRuns` | 0 | That hour stops after it has sent this many runs |
| `-Preplay.mock.sourceModel.stallSeconds` | 0 | And it sends nothing for this many real seconds, whatever `timeScale` is. The stalled limit is 120 seconds, so 150 or more shows the warning |

## 4.7 Measurements

Measured on one developer laptop (Apple M5 Max, 18 cores, 64 GB) against the stand-in warehouse at production scale: about 21,000 runs per hour, 54 KB average state, about 245 KB per run. The numbers in the tables below were sampled from outside every 2 seconds, before the built-in sampler and the coverage agent existed. The one-hour case was run again with both: 99.9 s wall, 952 MB peak process memory, 514 MB peak worker heap, 882 MB disk, and the same replay time with the coverage agent (54 s) as without it (55 s).

### One synthetic hour (20,651 recorded runs, 5.07 GB of rows)

| Run | Wall | Sync | Replay | Peak process memory | Peak disk |
|---|---|---|---|---|---|
| No modelled waiting (shows the laptop's own cost) | 102 s | 45 s | 54 s | 0.87 GB (2 JVMs) | 0.9 GB |
| With the source model, batch 2,000, one stream | 238 s | 180 s | 55 s | 0.89 GB (2 JVMs) | 0.9 GB |

- One sync worker handles 458 runs/s (112 MB/s of rows, gzip included). Four would handle about 1,800 runs/s. The warehouse delivers 92 to 370, so **the laptop is never the bottleneck of the sync**.
- One replay worker replays about 380 runs/s. Its peak heap was 339 MB of the 1 GB cap.

### Eight synthetic hours (155,622 recorded runs, 38.2 GB of rows), with the source model in real time

| Run | Wall | Pull rate with 4 streams | Note |
|---|---|---|---|
| Today's shape: batch 500, 4 queries | about 30 min (extrapolated) | **90.6 runs/s** (measured on 4 of the 8 hours) | The requirements say 92 runs/s, so the stand-in reproduces today's speed |
| **First session:** batch 2,000, 4 queries, 8 replay workers | **13.8 min** | **218 runs/s** | 2.4x faster pull. Replay ran while the sync went on |
| **Every later session:** the store is local | **78 s** | no warehouse traffic | Replay only, about 2,000 runs/s over 8 workers |

- **Memory:** peak summed process memory 4.4 GB with 9 JVMs (8 replay workers and the scheduler), about 0.5 GB per JVM. Peak heap of a replay worker: 344 MB.
- **Disk:** 7.0 GB at the end, all of it the store (38.2 GB of rows compressed 5.5x). Nothing else stays on disk.
- **Same results every time:** the three sessions over these hours gave identical verdict counts and the same 9 groups.

### Projection for 7 and 14 days

| Window | Recorded runs | First sync, batch 500 (today's shape) | First sync, batch 2,000 | Every later session (8 replay workers) |
|---|---|---|---|---|
| 7 days | about 3 million | 9.2 h | **3.8 h** | **18 min** on the sample agent, about 35 min at the current system's replay cost |
| 14 days | about 6 million | 18.4 h | **7.6 h** | **36 min** on the sample agent, about 70 min at the current system's replay cost |

How the numbers are derived:

- First sync: runs divided by the measured pull rate (90.6 or 218 runs/s).
- Later session on the sample agent: 2.88 ms per run per worker (448 worker-seconds for 155,622 runs), divided by 8 workers.
- Later session at the current system's cost: about 100 s per one-hour chunk ([requirements, section 5](0-requirements.md#5-the-earlier-pipeline-reference-only)), times the hours, divided by 8 workers.
- Store size: 5.5x on synthetic payloads would mean about 130 GB for 7 days and 180 to 360 GB for 14 days. Real payloads will compress differently.

What these numbers do not prove:

- The pull rates come from the **model** of the warehouse (a fixed cost of 8.3 s and 4.2 ms per run, fitted to "a 250-run batch is about 2x slower per run"). The real fixed cost decides the real gain. One probe on the real warehouse settles it.
- The sample handler is light and the payloads are synthetic. The coverage agent made no measurable difference on the sample, because it only instruments the classes in scope.
- The laptop has 18 cores. With 8 replay workers the replay used 8 of them.

## 4.8 What is built and what is only designed

"Built" means: in this repository, covered by `./gradlew build`, and run end to end on the mock environment.

| Id | Status | Note |
|---|---|---|
| R1 full window | **Built** | Named hours or whole days, up to 14 days |
| R2 verdicts | **Built** | Four verdicts, reason kinds, group signature |
| R3 strict answers | **Built** | Exact match, then same shape; unrecorded calls fail the run and are named |
| R4 production wiring | **Built** | Boundary overrides and a dependency-graph audit at start-up. A run-time tripwire for lazy look-ups is designed |
| R5 comparison | **Built** | State diff, call ledger, order marks, four rule kinds, refusal of wide rules |
| R6 coverage | **Built** | JaCoCo agent on every replay worker, merged per session, gap list in the report and in `gaps.json`. The report also shows every source file of the scope line by line: covered, partly run, never run. A scope entry that matches no class is refused at start-up. See "Compiler noise" below |
| R7 coverage verdict | **Built** | "covered" or "not covered" only for a full window of at least 3 days, all hours done, error share at most 1%, coverage measured. Checked on a 3-day synthetic window: "not covered, 3 lines" |
| R8 report | **Built** | JSON (schema 3), Markdown, self-contained HTML with six views (overview with a sign-off list and a chart of non-Match runs per hour, groups with filters and paging and reproduce commands, rule hits, coverage by source file with the marked source and the gap list, four resource charts, hours), in light and dark. Written next to the code, in `build/reports/replay/<session>/` |
| R9 reproduce | **Built** | `replayRun` from the store, with fetch by id as fallback. `replayCompare` shows fixed, broken and moved runs |
| R10 adapter | **Built** | `ServiceLoader`, one line |
| R11 resume | **Built** | Skips finished hours, refuses on a changed fingerprint, `rerun` of one hour |
| R12 isolation | **Built** | One child JVM per step; a failed hour is reported and the rest continues |
| R13 resource evidence | **Built** | The scheduler samples its heap, the process memory of all JVMs and the disk every 5 s. Every worker samples its heap every 2 s. `resources.csv`, and four charts of at most 600 points with the line broken at gaps. Process memory comes from `ps` (macOS and Linux) |
| R14 pre-checks | **Built** | Hours with data, free disk, store cap. The pre-check deletes nothing, also not on a dry run |
| R15 cleanup | **Built** | No raw rows on disk. Staging removed on every outcome and on interrupt. When `replay`, `replaySync` or `replayClean` starts: sessions older than 7 days, packs unused for 7 days, staging of a dead process. `replayClean` on request |
| R16 live progress | **Built**, tried on the mock | Every worker writes a progress file every 2 s. Every 30 s the scheduler prints a totals line (`pulling` or `replaying`) and an `in flight` line with a bar for every hour in flight. It also prints a `pulled` line for every hour, a `counting runs` line in a long pre-check, and a warning when an hour sends nothing for 2 minutes. A stalled hour is reported and not stopped (D19). A session that is started with `./gradlew -q --console=plain` shows the live panel in place of the lines: one screen with both stages, the hours in flight, the last changes and a map of the window, drawn again in place every second on the terminal of the session (D20). Every session writes its lines to `console.log` in its folder. The design is [7-live-progress.md](7-live-progress.md) |
| N1 speed | **Built**, measured on the mock | Section 4.7 |
| N2 warehouse load | **Built** | One setting. The stand-in refuses queries above the cap |
| N3 memory | **Built** | Fixed heap per JVM, streaming everywhere |
| N4 disk | **Built** | The store has a cap. When a session starts, packs of hours outside its window are evicted, oldest first. A window that cannot fit is refused and nothing is deleted |
| N5 time zone | **Built** | Refused in every JVM |
| N6 run time limit | **Built** | Names the last downstream call |
| N7 exit codes | **Built** | Note: Gradle itself exits with 1 and prints the tool's code ("non-zero exit value 10") |
| S1 data local | **Built** | Data root inside a git work tree is refused. A report folder inside a work tree is refused unless git ignores it |
| S2 identifiers | **Built** | `NoPrint`, report allowlist, logging refusal. The JDBC source does not even select the identifier when the adapter does not need it |
| S3 credentials | **Built** | The login comes from two environment variables only. A URL with a login and any secret-like option are refused |
| S4 no heap dumps | **Built** | |
| S5 synthetic data | **Built** | |
| JDBC data source | **Built, never run against a real warehouse** | Three queries, each filtered on `datadate` and `hour`, nothing sorted or grouped on the server. Specs check the SQL text, the bound values and the row mapping with Mockito on the JDBC types. The dialect and the column types of the real warehouse still have to be confirmed |
| Commands | **Built**, all seven | `replay`, `replaySync`, `replayRun`, `replayCompare`, `replayReport`, `replayProbe`, `replayClean` |
| Middle loop | **Built** | `-Preplay.runsOf=<session> -Preplay.verdicts=...` replays only the runs that were not a Match |
| Specs | **Built**: 94 spec classes and 651 tests in the framework, 2 spec classes and 19 tests in the sample agent | Every source file of the framework has a spec of its own, except two that hold only interfaces. The framework has an end-to-end spec on a small test agent of its own (`ReplayCommandSpec`), and the sample agent has another |

### Compiler noise the coverage gap list leaves out

JaCoCo knows the generated code of the Java and Kotlin compilers, not that of scalac. Without a filter, almost every Scala line with `==` or `match` shows as "partly run". The framework reads the bytecode of the classes in scope and leaves out:

| Noise | Why it can never be run by the new path |
|---|---|
| Methods of a case class (`copy`, `productElement`, `equals`, ...) and of its companion (`apply`, `unapply`, ...) | Written by the compiler on the line of the class |
| Default-argument methods (`name$default$2`) | Only run when the argument is left out |
| Static forwarders to a companion object | Exist for Java callers |
| The "no case matched" branch of a match that cannot fail | It only throws `MatchError` |
| The null check in front of every `==` between objects | Only runs when the left side is null |

On the sample agent this turns 10 reported lines into the 3 real ones: a catalog error that never happens in the recordings, the step after the planted stock check, and a default of the output mapper that is never used.

### Still only designed

- One streaming query per hour instead of id batches (decision D2, option C). Only worth building if the probe says the fixed cost still dominates.
- Packs that store the OUTPUT state as a delta of the INPUT state, or zstd (decision D3). Only if disk becomes the limit.
- A run-time tripwire for boundaries that are looked up lazily (R4).
- Process memory on Windows (`ps` does not exist there; the chart then shows a gap).

## 4.9 Moving the code into the real repository

| Step | What to change | Where |
|---|---|---|
| 1. Engine types | Delete the `engine-standin` module and depend on the real engine. Fix the imports of `EngineWiring`. If the real handler effect is not `Future`, or retries work differently, change `EngineWiring.runTask` | one file |
| 2. Request context | Install the context the way the engine expects it, inside `EngineWiring.runTask`. Today fakes can read it from `CurrentRecording.requestContext` | one file |
| 3. Data source | Set `replay.source.kind = jdbc`, `replay.warehouse.url` and the two table names. Export `REPLAY_WAREHOUSE_USER` and `REPLAY_WAREHOUSE_PASSWORD`. Check the three SQL statements in `JdbcWarehouseRepository` against the real dialect and column types (`datadate` is bound as text, timestamps are read in the production zone). Then run `replayProbe` on one busy hour | settings, maybe one file |
| 4. Gradle tasks | Apply `gradle/replay-tasks.gradle.kts` in the agent module's build file, one line. It adds seven tasks, from `replay` to `replayClean`. Set `replayZone` in `gradle.properties` and `replay.productionZone` in the adapter's settings | build script |
| 5. Logging | Point `ReplayLogger` at the project logging helper. `SessionLog` listens to the same logging, to write `console.log` and to keep the console silent under the live panel: point it at the helper too | two files |
| 6. Annotations | The code uses `com.google.inject.Inject` and `Singleton`. Swap the imports if the repository uses another package | imports |

What we expect to break:

- **ArchUnit rules.** The code follows the rules by hand, not by a tool. Likely findings: bootstrap objects (`Bootstrap`, the `main` objects, `AdapterRegistry`) are not created by Guice, because they run before the injector exists; two files that hold only interfaces have no spec.
- **The test runner.** This build runs ScalaTest through `scalatest-junit-runner`. Use the repository's own way.
- **Production modules with eager singletons.** Replay builds the real production injector. A module that opens a connection at start-up would try to do so. Such a binding needs a replay override.
- **Boundaries not named by convention.** The audit finds boundaries by name (`*Client`, `*Proxy`, `*Repository`). Another convention is one setting (`replay.wiring.boundarySuffixes`).
- **States that do not round-trip.** If decoding and encoding a state drops unknown fields, every run shows differences. The adapter's `StateCodec` must keep the whole state.
- **Hidden inputs.** Clocks and random ids in the new path show up as differences. Each needs an ignore rule (the sample has two).
- **Work item order.** The pack keeps work items in the order of their INPUT rows (`created_at`). If the legacy agent used another order, recorded calls are answered out of turn.

## 4.10 Known deviations from the code rules

| Rule | State |
|---|---|
| Scala only, Gradle Kotlin DSL for configuration only | Followed. The HTML report template is a resource file with plain JavaScript |
| Guice creates every non-model class | Followed for all services. Not for bootstrap objects and Guice modules |
| `Either` and `EitherT` for expected failures | Followed. Specs use a helper that throws |
| Named arguments | Followed for Scala calls with more than one argument. Java APIs cannot take them |
| Injected dependencies named by their full type | Followed (`replaySettings: ReplaySettings`, `packReader: PackReader`) |
| Positive conditions | Followed: no `if (!x)` in the main sources |
| One spec per class | Followed. Two files have none, because they hold only interfaces with nothing to assert: `source/RunSource.scala` and `repository/WarehouseRepository.scala` |
| Few libraries | Every addition is listed in [3-decisions.md](3-decisions.md#libraries-the-framework-adds), plus `circe-literal` in specs |

## 4.11 Defects that the specs found

Writing a spec for every class showed about 30 defects in the main code. They are fixed, each with a spec, except the weak points at the end of this section.

### What was fixed

| Area | What was wrong | Now |
|---|---|---|
| Comparison | A masked value (`***`) was reported as changed when a call matched its recording by shape only | It matches anything, as it does in `CallMatcher` |
| Wiring | A new path that Guice cannot build passed the start-up audit, and the run then threw | The audit refuses it at start-up. An object that fails to build during a run makes that run a Mismatch, "new-path error" |
| Replay | An exception in the replay of one run was reported as "bad pack" and ended the hour without a summary | The run is reported as "unit failed", and the hour goes on (R12) |
| Replay | After a timeout, a failed rebuild of the object graph lost its reason | Every later run reports the reason |
| Replay | An interrupted run left its recording open | The recording is closed, and the worker ends |
| Pack reader | A damaged index line could ask for more memory than the runs file is long | It is a bad record of that run only |
| Pack writer | `finish` deleted the old pack before the new one was in place. `append` without an open pack dropped the line. `start` on an open pack left the first one behind | The old pack is put aside and comes back when the move fails. `append` is refused. The open pack is given up |
| Sessions | "latest" was the greatest session name of all agents | The newest session of this agent, by the time it started. A session of another agent, or of another schema version, is refused |
| Sessions | A session that cannot be read ended as "resume refused" in every command | Only `--resume` does that. The other commands give a set-up error (exit code 10) |
| Reports | A report that was written again showed a sync time of 0 and left out an hour that failed | It equals the first report. A failed hour leaves its summary on disk |
| Results | A result line that cannot be read was dropped | The read fails and names the line |
| `replayCompare` | It ran no pre-checks (S1) | It runs the same pre-checks as the other commands |
| `replayRun` | A fetch by id left an empty staging folder | Staging is removed whatever the outcome |
| Warehouse rows | A row kind that is not INPUT or OUTPUT was read as INPUT | The sync of the hour fails and names the kind and the run |
| Language of the machine | Keys, ids, paths and reports followed the locale of the JVM | They use one format on every machine. `Bootstrap` sets the same for the log lines |
| Resources | `stop` did not wait for a sample that was being written, and a resumed session lost its earlier samples | It waits, and a resumed session goes on in the same file |
| Scheduler | The thread pools stayed up when a worker future threw | They are shut down in every case |
| Settings | Only four limits were checked | Six more groups of limits are checked at start-up |
| Stand-in warehouse | Made-up runs repeated from hour to hour. A fetch by id invented a run for any id. A slot stayed taken when a sleeping query was interrupted. Two instances in one JVM could give a slot the same name | Each is fixed |
| Fingerprint | Names and contents went into the digest without their lengths | The lengths are part of it |

Two of these changes show to a user: a session of an older build cannot be resumed (its fingerprint was made another way, and the code changed anyway), and the made-up data of the stand-in warehouse differs from before.

### What is not fixed

- **The label of an order difference** reads `quota.reserve.before notifier.notify`, with a dot before "before" (`compare/CallComparer.scala`). It is only how the text looks.
- **The stand-in warehouse at its cap** (`mock/QuerySlots.scala`): a slot is taken first and counted after, so several processes that arrive together can all be refused. It errs on the safe side.
- **Three specs expect Unix:** `WorkerLauncherSpec` expects exit code 137 after a kill. They pass on macOS and Linux, not on Windows.
- **The HTML page** compares a rule status with the literal "approved", because the page cannot read the Scala constant.
- **Branches that no spec reaches** without a change of main code: a write that fails in the middle of a pack, the move of a finished pack that fails, the scheduler's pools after a worker future throws, an empty environment variable, the missing page template, and the shutdown hooks.
- **`ReplayModule`** is not tested with the real warehouse source, because no spec may use it.
- **An interrupt can leave workers behind** (`session/WorkerLauncher.scala`, and the shutdown hooks of `ReplayCommand` and `ReplaySyncCommand`). The hook stops the workers that run. But the queues of the scheduler can still start the workers of the next hours before the JVM ends, and nothing stops these. It was found when the live panel was tried with Ctrl-C on a `replaySync`: two such workers pulled their hours to the end, the staging folder of the session stayed, and the stand-in warehouse refused a session that was started 40 seconds later, because it counted 6 queries. R15 and N2 are not kept in this case. The live panel did not change this code, and the defect is not fixed yet.

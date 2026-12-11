# 3. Decisions: options, pros and cons

Each decision lists the options we considered, then the choice. The architecture in [2-architecture.md](2-architecture.md) is the sum of these choices.

## D1. How to make a 14-day window practical

This is the main decision. The others follow from it.

| Option | Pros | Cons |
|---|---|---|
| **A. Keep today's pipeline, tune it** (larger batches, caps as settings) | Smallest change. No data kept on the laptop. | Every code change still pulls 1 to 2 TB. The network alone needs about 4 h per session. The warehouse load repeats every time. |
| **B. Local pack store: pull once, replay many** | A code change costs only the replay (about an hour for 14 days). One run reproduces in seconds. Each hour loads the warehouse once per engineer. A new session after a code change is cheap. | Needs 100 to 400 GB of local disk for 14 days. Production data stays on the laptop longer. The first sync is still long. |
| **C. Shared snapshot** (a nightly export to shared storage, or a team cache) | One pull for the whole team. Fastest for each engineer. | Breaks S1 (data stays on the developer's laptop). New infrastructure and access control. |
| **D. Sample the window** | Fast. | Breaks R1 (no sampling). |

**Decision: B**, plus the tuning from A for the pull itself. `retain=none` gives the disk profile of A for people who cannot keep a store.

## D2. How to pull from the warehouse

| Option | Pros | Cons |
|---|---|---|
| **A. 500 run ids per `IN (...)` query** (today) | Known behaviour. | Pays the fixed query cost about 42 times per hour of data. |
| **B. Larger id batches, size is a setting (default 2,000), payloads compressed on arrival** | 1.8x to 4x faster by the source model. Same SQL shape. Heap stays bounded. | The gain depends on the real fixed cost. The warehouse may limit `IN` list length. |
| **C. One streaming query per hour** (join on the hour's run ids), group rows locally with spill files | Pays the fixed cost once per hour per table. | Rows arrive unordered and an hour is 4 to 7.5 GB, so grouping needs spill files. One long query fails as a whole. The join cost on this warehouse is unknown. |
| **D. Server-side export to files** | Fastest in theory. | Needs warehouse features and rights beyond a read-only login. Data leaves through another channel (S1). |

**Decision: B now.** `replayProbe` measures the real fixed and per-run cost. If the fixed cost still dominates at 2,000, add C. It fits behind the same `RunSource` interface, so nothing else changes.

## D3. Pack format (how recorded runs are stored locally)

| Option | Pros | Cons |
|---|---|---|
| **A. Raw JSONL batch files** (today) | Simplest. | 5 to 10x larger. No way to read one run alone. |
| **B. JSONL with one gzip member per run, plus an index** | Readable with `gunzip` and `jq`. One run can be read alone. JDK only, no new library. | gzip is slower and weaker than zstd. Input and output state are both stored in full. |
| **C. Custom binary format, OUTPUT stored as a delta of INPUT** | About 40% smaller. | Not inspectable. More code and more risk in the one place that must be exact. |
| **D. Embedded database** (SQLite, RocksDB, H2) | Indexing for free. | A new library. Opaque files. No real need. |

**Decision: B.** Add the delta from C only if the store cap forces it. zstd would be one more library.

## D4. Process model

| Option | Pros | Cons |
|---|---|---|
| **A. One JVM, threads** | Simplest. No start-up cost. | One out-of-memory or one stuck handler stops everything (R12). All hours share one 1 GB heap. Coverage cannot be split per hour. |
| **B. Scheduler plus one child JVM per unit step** (same as today) | Real isolation. One coverage file per hour. Resume is trivial. | Each hour pays a JVM start and warm-up (a few seconds out of 1 to 2 minutes). |
| **C. Scheduler plus a pool of long-lived workers with a work protocol** | Warm JVMs, no restart cost. | A protocol and supervision code. Leaks carry over between hours. |

**Decision: B.** Move to C only if measurements show the start-up cost matters.

## D5. Unit of work

| Option | Pros | Cons |
|---|---|---|
| **A. One hour** | Matches the partitions and the "every hour has data" pre-check. 336 units for 14 days. Easy to say what is done. | Uneven sizes: the late-evening hour is almost 2x the average. |
| **B. A fixed number of runs** | Even sizes. | Needs all run ids first. Does not match partitions. "Which hours are done?" becomes hard. |
| **C. One day** | Few units. | 100 GB units. One failure loses a day. Poor parallelism. |

**Decision: A.**

## D6. How a fake gets the right recording

| Option | Pros | Cons |
|---|---|---|
| **A. A new injector per run, with fresh fakes** | Pure. No shared state. | Building an injector costs milliseconds, times millions of runs. Production singletons are rebuilt every run. |
| **B. Singleton fakes that read a per-run `CurrentRecording`** | One injector per worker. A fake is an ordinary Guice class of a few lines. | Needs "one run at a time per worker" (true by D4). A late call after a timeout must be cut off: the recording is closed and the worker rebuilds its injector. |
| **C. Fakes generated by the framework from the recorded calls** | Nothing to write. | Only the agent team knows how method arguments map to the recorded request JSON. Magic, and hard to debug. |

**Decision: B.**

## D7. How a call is matched to a recording

| Option | Pros | Cons |
|---|---|---|
| **A. Strict order:** the n-th call must be the n-th recording | Simplest. | Any harmless reorder becomes a mismatch. Parallel calls have no stable order. |
| **B. First unused call with the same dependency, method and exact request** | Strict. | A changed request value shows as "unrecorded call". The engineer cannot see what changed. |
| **C. Two steps:** exact first, then same shape, marked "changed" | Still answered only from this run's recording. A changed request shows as a value diff. | When several calls share a shape, the same-shape answer may be the wrong one. It is marked "changed", so it is visible. |

**Decision: C.** Order is checked only for pairs the adapter names.

## D8. Coverage

| Option | Pros | Cons |
|---|---|---|
| **A. JaCoCo agent on every replay worker, then merge** (same as today) | A library the project already uses. Exact lines. One file per hour keeps resume simple. | Agent overhead of a few percent. |
| **B. Offline instrumentation of the agent classes** | No agent. | Build complexity. The classes under test are no longer the production classes (R4). |
| **C. One long-lived agent with remote dumps** | No per-JVM files. | Does not fit one JVM per unit. |

**Decision: A.**

## D9. Reports

| Option | Pros | Cons |
|---|---|---|
| **A. Static HTML tables written by Scala** | No JavaScript. | No filters or paging (R8 needs them). |
| **B. Self-contained HTML:** embedded JSON, a little plain JavaScript, hand-written inline SVG charts | Filters and paging, works offline, no library. | Hand-written JavaScript and SVG to maintain. |
| **C. A local web server or notebook** | Rich. | More moving parts. Not self-contained. |

**Decision: B.** The JSON report is the source of truth. Markdown and HTML render the same model.

The page is laid out as a small application: a navigation on the left and one view at a time (overview, runs that are not a Match, rules, coverage, resources, hours). It is still one file with no network use: the icons are drawn in the page, the fonts are the system fonts, and the part of the address after `#` selects the view.

The content keeps a fixed width and stands in the middle, under a top bar that spans the window. On a large screen the reader can switch the content to the full width of the window. A chart is drawn at the real width of its card and drawn again when that width changes, so its text keeps one size on a phone and on a very large screen.

## D10. The stand-in warehouse (mock environment)

| Option | Pros | Cons |
|---|---|---|
| **A. A synthetic source that generates rows on demand from a seed, and applies the source model** (fixed cost, per-run cost, contention, drift) | No disk. Deterministic. Any window size. Reproduces the timing of section 3.3. Can enforce the N2 cap. | Does not test SQL text. |
| **B. Generate partition files on disk and read them** | Closer to tables. | 5.7 GB per synthetic hour, 45 GB for the 8-hour benchmark. |
| **C. An embedded SQL database** (H2 in MySQL mode) | Tests SQL. | One more library. The dialect differs from the warehouse anyway. |
| **D. A MySQL-protocol server in Docker** | Tests the JDBC path end to end. | Needs Docker. Still not the warehouse dialect. |

**Decision: A** for specs and benchmarks. The SQL of the JDBC source gets a spec with Mockito on the JDBC types. D is an optional later check.

## D11. Where the engine stand-ins live

| Option | Pros | Cons |
|---|---|---|
| **A. Inside the framework module** | Two modules, as the requirements say. | The sample agent's production code would depend on the framework, which C2 forbids. |
| **B. A tiny separate module `engine-standin`** | Mirrors reality: engine types come from the engine. Delete the module when moving the code. | Three modules instead of two. |

**Decision: B.** The framework is still one module.

## D12. What happens to a pack after its replay

| Option | Pros | Cons |
|---|---|---|
| **A. Always delete** (today) | Least data on the laptop. Smallest disk. | Every session pulls again. |
| **B. Keep, with a size cap and a 7-day unused limit** | Everything in D1. | Production data stays on the laptop for days. |
| **C. Keep until deleted by hand** | Simplest. | Unbounded. Breaks N4 and R15. |

**Decision: B by default, A with `retain=none`.** This is a policy choice for the organisation (open question 1).

## D13. Where the reports are written

| Option | Pros | Cons |
|---|---|---|
| **A. Under the data root**, in the session folder | Nothing of a session is ever inside a repository. | Hard to find. The IDE does not show it. It is far from the code it talks about. |
| **B. Next to the code, in the build folder of the agent's module** | Where test and coverage reports already are. One click in the IDE. | The folder is inside the git work tree, so S1 needs a guard. `./gradlew clean` deletes the reports. |
| **C. Next to the code, in a folder of its own** (for example `replay-reports/`) | Survives `clean`. | Needs a new ignore entry in every repository. Easy to commit by mistake. |

**Decision: B.** Recorded data and results stay under the data root. Only the report moves, and a report holds no raw payload (S2). The guard: when the report folder is inside a git work tree, the tool asks git whether it ignores the folder and refuses to start when it does not. `replayReport` writes the reports of a session again after a `clean`.

## D14. How coverage is shown in the source

| Option | Pros | Cons |
|---|---|---|
| **A. A gap list only** (class, file, line) | Small. | The reader has to open each file and find the line. Not what people expect from a coverage report. |
| **B. JaCoCo's own HTML report** | Familiar. No code to write. | Needs one more JaCoCo module. It does not know the Scala noise filter, so it marks lines the gap list calls fine, and the two would disagree. Many files instead of one page. |
| **C. Our own source view inside the report page** | Same line states as the gap list and the verdict. One self-contained page. A gap opens its file at its line. | The source of the scope is copied into the report. A little more JavaScript. |

**Decision: C.** The gap list stays, as the flat list for tools (`gaps.json`).

## D15. The syntax of a rule's path pattern

A rule does not search a document. The comparison has already found the differences, each with its path, and a rule only has to say which paths it covers.

| Option | Pros | Cons |
|---|---|---|
| **A. JSONPath** (`$.history[*].at`) | Known to many. Filters on values (`[?(@.event == 'x')]`). | It selects nodes from one document, but a difference may be a key that one side does not have. It needs a library with its own JSON model, or our own parser. Filters, slices and `..` make it hard to prove that a rule cannot hide a whole state. It has no place for the call part of a rule. |
| **B. The path the report prints, with wildcards** (`state:/history/*/at`, `call:quota.reserve:request/traceId`) | The engineer copies a path from a report group and replaces an index with `*`. Matching is a walk over a few segments. "Too wide" is a check of ten lines. One syntax for states and calls. | Our own small syntax. No filter on values. A key that contains `/`, or is named `*`, cannot be written. |
| **C. A regular expression on the path** | No parser. | Easy to write too wide, hard to review, and "too wide" cannot be checked. |

**Decision: B.** `*` is one key or index, `**` is any depth, and a pattern covers everything below it. If a rule ever needs a condition on a value, add that as a separate field of the rule.

## D16. How the progress of a worker reaches the console

D16 to D20 belong to the live progress (R16). The whole design, with the lines the console prints, is in [7-live-progress.md](7-live-progress.md).

This is the main decision of them. The pull runs in a worker JVM, and the console belongs to the scheduler JVM.

| Option | Pros | Cons |
|---|---|---|
| **A. The scheduler watches the pack that is being built** (the size of the files in staging) | No change in the worker. No new file. | The pack grows once per batch, not per row. In the run of [7-live-progress.md, section 7.1](7-live-progress.md#71-the-problem) it stood still for about 35 seconds, then grew by about 85 MB. Inside a batch, a slow query and a dead one look the same. It shows no rows and no phase. The replay step has nothing similar to watch. |
| **B. The worker prints progress lines, and the scheduler passes its output on** (the worker inherits the console, or the scheduler reads a pipe) | The smallest change. No delay. | Every text a worker prints would reach the console. That includes an error message of the driver or of a decoder, which can quote recorded data (S2). To be safe the scheduler has to parse the lines and print only what it understands. Then the log text is a protocol. Totals, speed and time left over 4 workers still need one place that adds them up. A pipe also ties the processes together: a scheduler that does not read blocks the worker. |
| **C. The worker writes a small progress file, and the scheduler reads it on a timer** | It fits what is there: a worker already talks to the scheduler only through files in its unit folder (`unit.json`, `sync-heap.csv`), and it already has a 2 s timer for its heap. The file has a fixed set of number fields, so nothing recorded can get into it (S2). The scheduler reads when it wants to, so a busy scheduler never blocks a worker. A file that stops changing is a signal of its own: the worker JVM itself is stuck. A spec only has to write a file and read lines. The last state of a failed hour stays on disk. | The console is up to 2 s behind the worker. One more file per step in the layout. One small write every 2 s per worker. |
| **D. A channel between the processes** (a local socket, or JMX) | No delay. Typed. | Ports, a protocol and supervision code. A listening port can raise a firewall prompt on a laptop. It breaks the rule of section 2.4 that a worker talks to nobody. |

**Decision: C.**

## D17. What the console prints, and when

| Option | Pros | Cons |
|---|---|---|
| **A. A bar that is drawn again in place** | Known from download tools. Uses one line of the screen. | Not possible here. Gradle passes on whole lines from a `JavaExec` task, and it owns the last line of the terminal for its own status. In a file or a CI log every redraw becomes a line. |
| **B. A line per event:** every batch, every hour | Simple. Nothing to set. | When nothing happens, nothing is printed. That is exactly the case the engineer must be able to see. 14 days are about 3,700 batches. |
| **C. A block on a timer:** totals, then one line for every hour in flight | Complete. A line of its own has room for a bar, and a column of bars is quick to scan. | With 4 pulls and 8 replays in flight that is up to 13 lines each time. The totals drown. And a change, such as a stalled hour, waits for the next block. |
| **D. Two kinds of lines.** On a timer: a totals line for the stage the session waits for, and a second line with all hours in flight. At once: a line when something changes (an hour is pulled, fails, stalls, moves again) | The timer lines are the heartbeat: while they come, the tool is alive, and they always say how far, how fast and how long. A change line carries what must not be missed. Two lines per interval. | A row of numbers is harder to scan than a column of bars. A session of many hours prints many heartbeat lines: 120 pairs an hour at 30 s. |

**Decision: the two kinds of lines of D, with the block of C on the timer.** Every 30 seconds, with the first lines after 5 seconds: a totals line for the stage the session waits for, and under it a line with a bar for every hour in flight. At once: a line when something changes. The lines themselves are in [7-live-progress.md, section 7.6](7-live-progress.md#76-what-the-console-shows).

- **Decided in review, after the first test of the code.** The first version of the code was option D as it stands in the table: one line with all hours in flight. A column of bars turned out easier to scan than a row of numbers. The one line is removed, and there is no setting for the style.
- **The price is more lines.** A heartbeat has one line for the totals and one for every hour in flight. That is up to 5 lines for a pull with 4 queries, and up to 9 for a replay with 8 workers. It is never the 13 lines of option C, because only one stage is shown at a time. The interval is a setting for a session that prints too much.
- **A bar is plain text.** It has 20 places of `#` and `.` on a whole line, and the line is printed again at every interval. Nothing is drawn again in place, which is what rules out option A.
- **Option A became possible later, with two Gradle flags.** Gradle passes output that is drawn in place on when it is started with `-q --console=plain`. The live panel of [D20](#d20-how-a-live-panel-reaches-the-screen) uses that. The lines of this decision stay the default: they need no flags, and they read the same in a terminal, in a file and in a CI log.
- **The stage the session waits for** is the pull while hours remain to pull, and the replay after that. While the pull runs, the replay shows through its `hour ... done` lines, as today.
- **Every line has a label** (`pulling`, `in flight`, `replaying`), so each line can be read and searched on its own.
- **Why 30 seconds:** in the source model a batch of 2,000 runs takes 17 to 35 seconds. So nearly every line shows new runs, and the engineer waits half a minute at most to see that the pull is alive.

## D18. How slow and stalled are told apart

Between two batches a pull is silent for a while, and that is normal: the warehouse sends nothing during the fixed cost of a query. The question is how long a silence may last before the tool calls it a problem.

| Option | Pros | Cons |
|---|---|---|
| **A. Fixed limits, one setting each.** Stalled: no new data for 2 minutes. Slow: under half the speed of the other hours of this session | Easy to say and easy to test. The engineer can predict what the tool will call stalled. Nothing is stored. | A fixed limit can be wrong for a warehouse nobody has measured: too short gives a false alarm in a slow office hour. It is only a warning (see D19), and a setting. |
| **B. Limits from the probe.** `replayProbe` stores the fixed cost it measured, and stalled is a multiple of it | Fits the real warehouse. | A stored result that must exist and be fresh. The fixed cost drifts 2 to 4 times over the day anyway. More to explain. |
| **C. Limits learned in the session:** a multiple of the gaps seen so far | No setting. | It knows nothing in the first minutes, which is when the engineer watches. Hard to predict and to test. A connection that dies slowly teaches the tool that long gaps are normal. |

**Decision: A.**

Why 2 minutes: the longest normal silence is the fixed cost of a query. In the source model that is 8.3 s for one stream and 17 s for four. The drift over the day makes it 2 to 4 times longer: 35 to 69 seconds. The worst batch seen in production took about 35 seconds as a whole. Two minutes is well above all of these.

## D19. What the tool does about a stalled hour

| Option | Pros | Cons |
|---|---|---|
| **A. Only report it** | Nothing new can go wrong. | A worker with a dead connection waits for ever, and the session never ends. An overnight sync is found in the morning at 335 of 336 hours, still running. |
| **B. Report it, and stop that worker after a second, longer limit.** The hour fails alone (R12) and the other hours go on. Resume or rerun does it again | The session always ends. A stopped worker takes the path of any failed worker today, and its staging is removed (R15). | A limit that is too short stops a pull that was only very slow. So the limit is long (15 minutes), it lies above the query timeout, and it can be switched off. |
| **C. Stop it and start the hour again at once** | Nothing to do by hand. | It sends the same queries again to a warehouse that may be the cause. Retry counts and waiting times are new states to get right. Resume and rerun exist already. |

**Decision: A.** It was taken in the review of the design: the change adds the display, and it does not change what the tool does to a worker.

- **What ends a stalled hour stays as it is today.** The query timeout of the driver (`replay.warehouse.queryTimeoutSeconds`, 10 minutes) cancels a query that runs too long, when the driver is still able to. The hour then fails alone (R12), and a rerun pulls it again. When the driver cannot cancel, the engineer ends the session with Ctrl-C.
- **The new part is that the engineer can see it.** The console names the hour and says how long it has been silent, so the engineer can decide.
- **Option B stays a candidate for a later change.** The first version of the design proposed it. If it is taken up: the limit must count from the last data, so that a pull that still receives rows is never stopped. A stopped hour keeps nothing, because a pack enters the store only when its hour is complete. And the limit must lie above the query timeout, so that the driver's own message comes first.

## D20. How a live panel reaches the screen

The lines of D17 are a log. A live panel is one screen that shows the whole session and is drawn again in place. D17 ruled that out for the console of a session: Gradle passes on whole lines from a `JavaExec` task, and it owns the last line of the terminal. The question is whether a panel is possible another way, and how.

| Option | Pros | Cons |
|---|---|---|
| **A. The session draws the panel on its own terminal,** when Gradle is started with `-q --console=plain` | One command in one terminal. Scala with specs. | Two flags to add. A terminal cannot scroll lines and hold a screen in place at once, so the lines must go somewhere else while the panel is up. The session cannot see its terminal. |
| **B. Gradle's own status line** shows the totals | One terminal, nothing to start. | Only Gradle's internal interfaces write there, and they can change with every Gradle version. The code for it would be logic in the build, which C1 keeps out. And it is one line, not a panel. |
| **C. The scheduler writes its screen to a file, and a shell script shows it** in a second terminal | A few lines of shell. No second Gradle. | A shell script is source that is not Scala (C1), the build cannot test it, and it does not run on Windows. |
| **D. The same file, and a Scala command `replayWatch` shows it** in a second terminal | Scala with specs. The console of the session keeps its lines. | A second command to start, in a second terminal, with the same two flags. A second Gradle daemon. |
| **E. Only the file.** The engineer shows it with `watch cat` | No viewer to build. | `watch` is not on every machine. The engineer has to find the path of every new session. Nothing says that a session has ended or stopped. |

**Decision: A.** A session that is started with `./gradlew -q --console=plain` draws the panel itself, and its lines go to a file. Without the two flags a session prints the lines of D17, as before.

- **D was built first, and taken out in review.** The first version of this decision held A to be impossible under Gradle, and chose D. The trial for D then showed that Gradle passes a screen that is drawn in place on at once, when it is started with `-q` and `--console=plain`. What holds for a viewer holds for the session itself. And a second command in a second terminal is more than an engineer should have to start to see a session. So the viewer and its file are removed, and nothing of D is left as an option.
- **Why the two Gradle flags:** a screen that is drawn in place has no line ends. It was tried with a `JavaExec` task: without `-q` Gradle holds such output back until a line ends, and with its own console it draws its status over the panel. The Gradle tasks pass both values on to the command, and a session draws only when they are `plain` and `quiet`. A session without them prints one line that names the two flags.
- **The lines go to a file.** Every session writes the lines of its console to `console.log` in its folder. While the panel has the terminal, the console itself is silent, and the lines are in that file only. The result lines are printed under the last screen. So no line of D17 is lost, and what a session printed can still be read when the terminal is closed.
- **The scheduler draws the screen.** The numbers and the state of every hour live in the scheduler JVM. The panel is made from the view that the lines are made from, so the two cannot differ.
- **The screens go to the stream of the lines.** The lines of the tool go to the error stream. The screens go there too, so the first lines, the screens and the last lines reach the terminal in the order in which they were written. This was tried: on two streams nothing keeps that order.
- **The session cannot see its terminal.** Under Gradle the command has no terminal of its own. It cannot ask for the size, so the panel has a fixed width of 110 columns. And it cannot tell a terminal from a file, so a session whose output goes to a file or to a CI log is started without the two flags, or with the panel turned off.
- **The price of D is gone:** no second Gradle daemon, and no file that is written every 2 seconds for a viewer that may not run.
- **The layout and the rules are in** [7-live-progress.md, section 7.12](7-live-progress.md#712-the-live-panel).

## Where this design differs from the current system

| Area | Current system | This design | Why |
|---|---|---|---|
| Data lifetime | fetch, replay, delete, per chunk | pull once into a store, replay many times | N1 |
| Stage coupling | fetch, replay, report chained per chunk | sync and replay are separate queues with separate limits | replay while syncing; N2 applies only to sync |
| Local format | JSONL batch files | one gzip member per run, an index, a manifest | size, single-run access |
| Raw data on disk | until the chunk is done | never: compressed on arrival | N4, R15 |
| Parallelism | 4, fixed in code, for everything | two settings: warehouse queries (4) and replay workers (cores) | N2, known weak spot |
| Batch size | 500, not exposed on the pipeline | a setting, default 2,000 | the query cost is mostly fixed |
| Resume | reruns unfinished chunks from their fetch | reruns only the missing step; packs survive | R11 |
| After a code change | resume refused, pull everything again | resume refused, new session reuses the store | R11 without the cost |
| Reproduce one run | fetch by id | read from the store; fetch by id only as a fallback | R9, the inner loop |
| Re-check a fix | full pipeline | replay only the non-Match runs of a session | the middle loop |
| Call matcher | first unused call with the same keys | exact first, then same shape marked "changed" | R5 needs "changed" |
| Missing fake | fails the run | also found at start-up by a graph audit | fail in seconds, not after hours |
| Report step | a third JVM per chunk | done by the replay worker (`unit.json`) | fewer processes |
| Build plugin | Kotlin plugin | none: `JavaExec` tasks, all logic in Scala `main` classes | C1 |
| Commands | `replayFetch`, `replayCoverage` | `replaySync`, `replayProbe`; coverage is part of `replay` and `replayReport` | follows the two halves |
| Words | "run" means two things | "recorded run" and "session" | clarity |
| While it runs | one line when an hour is done | progress lines every 30 s, a line for every pulled hour, a warning for a stalled hour. With two Gradle flags: the whole session on one screen that is drawn in place | R16 |

## Libraries the framework adds

| Library | Needed for | Note |
|---|---|---|
| `co.helmethair:scalatest-junit-runner` (test runtime only) | Lets Gradle's `test` task run ScalaTest specs | Replace with whatever the real repository already uses |
| Spotless Gradle plugin | `./gradlew spotlessApply` with Scalafmt | A build plugin, not a library |
| `org.jacoco:org.jacoco.core` and the agent runtime jar | Merge and analyse coverage in Scala; the agent jar is started on every replay worker | Both are part of JaCoCo |
| ASM (`org.ow2.asm`), which JaCoCo brings along | Read bytecode to find the code scalac generates, so the gap list is free of compiler noise | No new download: it is a dependency of JaCoCo |
| `com.mysql:mysql-connector-j` | The MySQL-protocol JDBC driver | Its protobuf dependency is excluded |
| `com.github.luben:zstd-jni` (optional) | Smaller and faster packs | Not needed. Only if disk becomes the limit |

Not added: an embedded database, Docker, a logging library. The logging helper uses the JDK's `System.Logger`. In the real repository, point it at the project logging helper.

## Open questions

1. **Data policy:** is a local store with a size cap and a 7-day unused limit acceptable under S1 and R15? If not, the default becomes `retain=none`.
2. **Disk budget:** how many GB may the store use on a developer laptop?
3. **Warehouse:** the real fixed and per-run query cost (`replayProbe`), and the longest allowed `IN` list.
4. **"Covered":** is an empty gap list the bar, or a threshold?
5. **Error share (R7):** we count replay errors and failed units. Do missing data and out-of-scope runs count too?
6. **Boundaries (R4):** is "a type named `*Client`, `*Proxy` or `*Repository`" the right way to find boundaries in the dependency graph?
7. **Engine:** how does the real engine pass the request context and apply retries? Only `EngineWiring` depends on the answer.
8. **Guice annotations:** `javax.inject`, `jakarta.inject` or `com.google.inject`? The framework uses `com.google.inject`, which works on every Guice version.
9. **Stalled limit (R16):** is 2 minutes without data right for the real warehouse? The first probe should check it: a good value is about three times the fixed cost of a query at 4 streams.
10. **Long sessions (R16):** a first pull of 14 days prints about 720 heartbeats of up to 5 progress lines at 30 seconds. Should the interval grow by itself after the first minutes, or is the setting enough?

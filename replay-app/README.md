# Replay App demo

A small web app that starts a replay with a button, follows it on a page of its own, and shows the report.

It is a demo of the user journey in the design "Replay user journey". The replay is real: the framework of this repository runs it. The image registry, the warehouse and the login are stand-ins or left out, so the demo runs on one laptop and holds made-up data only.

The pages have the look of the design "Replay App": the top bar, the list of replays, the page New replay, the page of one replay, and the report with its six tabs. See [The look of the pages](#the-look-of-the-pages).

## Start it

You need JDK 21, and Node 22.22 or newer with npm.

```bash
./gradlew :replay-app-backend:run
```

Then open http://localhost:8080. Stop the App with Ctrl+C.

The first start takes a few minutes, because Gradle and npm download what they need. The command builds the framework, the demo images and the pages, and then it starts the server.

When Node is missing or too old, the command stops and says what to do. Install Node, check it with `node -v`, and run the command again.

## Try it

1. The first page is **Replays**: the list of all replays. It is empty at first. Press **New replay**.
2. Pick an image. The demo has three. `demo/task-service` has two builds, `demo-2` and `demo-1`. `demo/notify-service` has no task handler: pick it to see what the page says then.
3. Pick the task handler `fixture`. The list comes from the image.
4. Set the time range: a start and an end, each a date and a full hour. The times are in UTC. Take a day that is over, for example yesterday 00:00 to today 00:00. The line under **Start** names what is still missing.
5. Press **Start**. The page of the replay opens. Its address has the replay id: `/replays/<replay id>`. You can close the page and open the address again later. The replay goes on.
6. The page shows the state: **Queued**, **Pulling data**, **Replaying**, then **Done** or **Failed**. It updates by itself every 5 seconds. While the replay runs, the page shows the hours and the runs that are done, and the count of each verdict so far. A day takes about a minute.
7. When the replay is done, the page shows the report in six tabs.
   - **Overview** shows the share of each verdict, the runs that are not a Match for each hour, the sign-off, the largest groups, the coverage, and the time and memory.
   - **Not a Match** lists the groups of runs that are not a Match. Pick a verdict or type a word to filter them. Press a group to see the differences of its first run and its run ids.
   - **Rules** lists the rules of the comparison: what each one accepts, why, and how many runs it covered. The demo images have no rule, so the tab says "This replay has no rule. Every difference is a Mismatch."
   - **Coverage** shows how much of the code of the task handler the replayed runs ran. It opens on the first gap: a line that was never run, or only partly run. Press a gap in the list, or **Next gap**, to see its line in the source.
   - **Resources** shows four charts of memory and disk over the time of replaying, and the settings of the replay.
   - **Hours** has one row for each hour of the time range, with its runs, its times and its sizes. The last row is for all hours together.
8. Press **Copy link** to copy the address of the page. The address keeps the open tab, like `/replays/<replay id>?tab=not-a-match`. Press **Replay again**: New replay opens with the same task handler and time range. Pick the other build of `demo/task-service` and press **Start**.
9. Start one more replay while another one runs. It waits in the queue, and its page tells its place: "Position 1 in the queue. 1 of 1 worker is busy."
10. Go back to **Replays**. The list shows the newest replay first. A replay that runs shows its hours so far, like 14/24 h. A replay that is done shows the count of each verdict. The list updates by itself.

The made-up runs hold about 5% Mismatch and 5% Couldn't replay on purpose, so the report has something to show.

## What is real, and what is a stand-in

| Part | In this demo | In the real App |
|---|---|---|
| The replay | Real. The framework of this repository, in JVMs of its own | The same |
| The image registry | A folder, `backend/build/demo-images/`. Every folder in it with an `image.json` is one image. The file names the image, and it can say when the image was pushed | Harbor |
| The images | Three images. Two are builds of the small test agent of the framework's specs, with the same task handler. One holds no task handler. Their push times are made up | Images that the CI of MPBE pushed |
| The recorded runs | Made up by the stand-in warehouse of the framework | The warehouse |
| The App's database | H2, in one file | Not decided yet |
| The login | None. A setting names the user (`user.name`), and the App listens on this machine only (`127.0.0.1`) | Not decided yet |

Not in the demo:

- Harbor, and pulling an image from it.
- A login.
- A replay that runs without network and without logins. The demo only keeps the login of its own database away from the replayed code.
- Stopping a replay, and deleting old replays.

## How a replay runs

1. **Start** saves the replay in the database with the state `queued`, and puts it into the queue.
2. The queue runs one replay at a time. The others wait in the order they were asked.
3. The App starts the framework two times, each time in a new JVM:
   - `replay.cli.ReplaySyncMain` pulls the hours that are missing. The state is `pulling`.
   - `replay.cli.ReplayMain` replays every hour and writes the report. The state is `replaying`.
4. These JVMs get the jars of the framework and the jars of the picked image. Code of an image never runs inside the App.
5. While a replay waits or runs, its page asks `GET /api/replays/{id}` every 5 seconds, and the list asks `GET /api/replays` every 5 seconds. The App answers from its database and from the files that the framework writes. It reads counts and hour keys only.
6. When a replay is done, its page asks `GET /api/replays/{id}/report` one time. The App answers from `report.json`, the file that the framework writes next to its report page. So the page shows what the framework decided: the verdict of each group, and a value only where the framework wrote one. The App adds one thing, the time of the pull. The App pulls the missing hours in a step of its own, so the framework counts no time for it. The App takes that time from the store of the framework, for the hours that were pulled for this replay.
7. When the App stops, the replay that runs is stopped too. After the next start it is `failed` with a reason, and the replays that waited run.
8. A replay can fail before its first run: the image is gone, the pull fails, or a check of the framework refuses the replay. Or it fails part way: the App stopped, or the framework stopped after it had started on an hour. The App reads from the files of the framework which of the two it was, and the page says so.

## Where the data goes

Everything the App writes is in one folder, `~/replay-app-data`:

```
~/replay-app-data/
  db/                              the App's database
  data/                            the data root of the framework: the pulled runs and the sessions
  replays/<replay id>/             pull.log and replay.log
  replays/<replay id>/report/      the report that the framework wrote
```

- **The folder must be outside any repository.** The App does not start when it is inside a git work tree.
- **The database holds no recorded run.** It holds what was asked, who asked, the state, the times and the count of each verdict.
- **To start from zero,** stop the App and delete the folder.

## Settings

Every setting is `-PreplayApp.<name>=<value>`:

```bash
./gradlew :replay-app-backend:run -PreplayApp.port=9090 -PreplayApp.home=/some/folder
```

| Setting | Default | What it is |
|---|---|---|
| `port` | `8080` | The port of the App |
| `home` | `~/replay-app-data` | The folder for everything the App writes |
| `user.name` | `Demo User` | The name of the user. The demo has no login, so this name stands in for the logged-in user. The pages show it at the top right, and every replay keeps the name of the user who started it |
| `replay.options.mock.runsPerHour` | `400` | How many runs the stand-in warehouse makes up for one hour |

Put a value with a space in quotes, together with its name: `"-PreplayApp.user.name=Alex Tan"`.

All settings are in [reference.conf](backend/src/main/resources/reference.conf).

The login of the database comes from the environment only: `REPLAY_APP_DB_USER` and `REPLAY_APP_DB_PASSWORD`. Without them, the demo opens its local database file with the default login of H2.

## The API

The page http://localhost:8080/docs shows every endpoint and lets you call it.

| Endpoint | What it does |
|---|---|
| `GET /api/images` | The images, the newest first |
| `GET /api/handlers?image=<repository:tag>` | The task handlers of an image: the adapters that the App finds in it |
| `POST /api/replays` | Start a replay. The answer has the replay id |
| `GET /api/replays` | The newest 200 replays, the newest first. A replay that runs has its hours so far |
| `GET /api/replays/{id}` | One replay: its state, and its place in the queue or its progress. For a failed replay: whether it stopped before its first run |
| `GET /api/replays/{id}/report` | The report of a replay that is done: the totals, the groups of runs that are not a Match, the rules, the hours, the coverage, the resources and the timings. A replay with no report answers 404 and says why |
| `GET /api/replays/{id}/report.html` | The report page, as the framework wrote it. No page of the App links to it |
| `GET /api/settings` | What the pages must know: the zone, the longest time range and the name of the user |

Every error is JSON with one field, `message`.

In the report, each series of the resources has `gapSeconds`, as the framework wrote it. Two samples that are further apart than that have missing samples between them. A chart breaks its line there.

## Layout

```
replay-app/
  backend/                 the server (Scala)
    demo-images/           the name and the push time of each demo image
    src/main/scala/replay/app/
      config/              the settings
      model/               a replay, its state, its time range
      db/                  the database and the table of replays
      image/               the stand-in registry, and the task handlers of an image
      run/                 the queue, the replay JVMs, the files and the report of the framework
      service/             what a user can do
      http/                the endpoints and the server
  frontend/                the pages (TypeScript, React)
    src/
      components/          one file for each component of the design, under the same name
      pages/               the three pages
      styles/              the colours and fonts of the design, and the plain page for an address that the App does not know
      test/                the sample data of the design, and what the specs share
      api.ts               the calls to the App, and the shapes of its JSON
      format.ts            the fixed words, and how a time or a number is written
      newReplay.ts         the rules of the page New replay: the search, the time range, the line under Start
      replay.ts            the rules of the page of one replay: the steps, the bars of hours, the line of each state
      report.ts            the rules of the report: the tabs, the tiles, the chart, the sign-off, the filter of the groups, the rows of the rules and of the hours
      coverage.ts          the rules of the tab Coverage: the files, the gaps, the source of a file with a mark on each line
      resources.ts         the rules of the tab Resources: how the samples of a measure become a chart
      listbox.ts           the keys of a list in which one option is picked
      clipboard.ts         how Copy link puts the address on the clipboard
  adapter-lister/          a small program that prints the adapters of an image. It runs in a JVM of its own
  npm-starter/             a small program that starts npm for the pages. It runs in a JVM of its own
```

The build does not start npm itself. It starts `NpmMain` of `npm-starter/`, and that program starts npm. There are two reasons:

- **npm is found on the PATH of your terminal.** Gradle keeps a background process, the daemon, and it looks for a program on the PATH that the daemon was started with. A daemon from before Node was installed does not find npm. The small program is started new each time, so it does.
- **A missing Node gets a plain message.** Before npm starts, the program asks Node for its version. `package.json` names the oldest version that works, under `engines`. When Node is missing or older, the program says so and tells what to do.

## The look of the pages

The look comes from the design "Replay App": its handoff document and its frames. The pages follow three rules:

- **One component for each name of the design.** A component of the design carries its name in a `data-component` attribute. The component in `frontend/src/components/` has the same name and sets the same attribute.
- **One place for a colour.** The fixed values of the design are in `frontend/src/styles/base.css`. A component takes its colours from there.
- **The fonts come with the App.** Inter and JetBrains Mono are built into the pages. A page calls no other server.

| Screen of the design | In the App |
|---|---|
| The top bar | Built |
| Replays, also when there is no replay yet | Built |
| New replay, and New replay from Replay again | Built |
| One replay: Queued, Pulling data, Replaying, Failed | Built |
| The report: its six tabs, Overview and Not a Match | Built |
| The report: Rules, Coverage, Resources and Hours | Built |

A built page differs from its frame in a few places, on purpose:

- **A time range names its zone.** The hours of a time range are hours of the production zone, so the pages write "UTC" next to them: "Time range (UTC)", "Start (UTC)", "End (UTC)". A time that is not part of a time range, like "Started at" or the push time of an image, is in the time zone of the reader.
- **The App's own rules show before Start.** The line under Start also says "The time range can be 14 days at most." and "The time range must end before the current hour." These are rules of the App, with the App's words.
- **Every link and button shows the same blue ring** when the keyboard reaches it.
- **Copy link copies the whole address**, like `http://localhost:8080/replays/<replay id>`. The frame copies the path only, and a path alone does not open for a colleague. When the browser copies nothing, the button says "Could not copy".
- **A failed replay says "Fix the cause, then replay again."** The frame says "Fix the new code". The App cannot know that the new code is the cause: the image, the pull or a stop of the App can be the cause too. The words before it depend on where the replay stopped: "It stopped before the first run, so nothing was replayed." or "It stopped part way, so it has no report."
- **"Verdicts so far" has one more line:** "The verdicts of an hour show when the hour is done." The framework tells the verdicts of an hour at its end, so their sum can be behind "Runs done".
- **Some lines follow the numbers.** The demo has one worker, so a waiting replay reads "1 of 1 worker is busy." When no hour is missing, the page says "All 24 hours were already in the app. There is nothing to pull." and shows no bar.

The report differs from its frames in these places, on purpose:

- **The hours name their zone.** The chart is "Not a Match, per hour (UTC)", and the column of the groups is "Hours (UTC)".
- **The tab is in the address.** `?tab=not-a-match` opens the tab Not a Match. The Overview needs no name. A change of the tab adds no step for the Back button: Back leaves the replay.
- **Every group is closed at first.** The frame shows the first two open, as an example.
- **"Couldn't replay" has one spelling** on every page. The frame of Not a Match writes it with another apostrophe.
- **The column Rule names approved rules only.** The frame shows "expected-rounding (proposed)" there. The framework names a rule on a difference only when the rule is approved.
- **The words of the report stay as they are.** The frame writes types like "decimal" and "object(3)". The framework writes "number" and "object(3 keys)", and the App shows what the report says.
- **The run ids box shows every run id that the report keeps**, up to 1,000 for one group, and scrolls inside itself. The keyboard reaches the box, and the arrow keys scroll it. A line of run ids breaks only between two ids, so that an id stays in one piece.
- **The chart follows the time range.** Up to 72 hours it has one bar for each hour. A longer time range has one bar for each day, and the title says "per day". With more than one day, the labels name the day too. A bar is 40 px wide at most. When every run is a Match, the chart says "Every recorded run is a Match."
- **A small share still shows in the bar of verdicts.** A piece is at least 10 px wide from 1%, 6 px from 0.1%, and 4 px under that. A verdict with no run has no piece.
- **A count is written once.** The tile Recorded runs shows a big count in short, like 1.28M, with the exact count under it. A count that is written in full has no second copy.
- **The sign-off is worked out from the numbers of the report:** the hours that failed, the runs that are a Mismatch, the runs that could not be replayed, the coverage verdict, and the rules that were never used or are only proposed.
- **Wall time is the time from the start of the replay to its end**, with the pull.
- **A screen reader gets full names.** It reads a tab as "Hours 24", a chip as "Mismatch 3", and a group as one sentence: "Mismatch: state /total changed, difference. 470 runs, 4.84% of all runs. Hours 00:00 to 23:00."
- **A narrow window still works.** The frames are 1280 px wide. Under 840 px the five tiles stand in two columns. Under 940 px the list of groups scrolls sideways.

The tabs Rules, Coverage, Resources and Hours differ from their frames in these places, on purpose:

- **The table of hours names its zone:** "Hour (UTC)".
- **The charts say "MB over the 17 minutes of replaying".** The frame says "since the replay started". The framework measures while it replays the runs, so the time of the pull is not on the charts.
- **The lists of files and of gaps are lists with one picked option.** The frame has one button for each file and each gap. In the App the Tab key reaches one option of a list, and the arrow keys, Home and End move from there. So a list of hundreds of files is one stop for the keyboard.
- **The source view holds the whole file.** The frame shows thirty lines. The App shows thirty lines at a time in a window that scrolls, with the line of the picked gap in the middle. The keyboard reaches the window, and the arrow keys scroll it.
- **The gaps stand in the order of the files:** the file with the most gaps first, and down each file. **Previous gap** and **Next gap** go around the two ends of the list.
- **A list of gaps says when it is only a part.** The report of the framework keeps 500 gaps at most. Then a line under the list says so, like "The list holds 500 of the 1,234 gaps. The source of a file marks every gap of the file."
- **A long name goes on in the next line at a fitting place:** a class name and a file name after a dot, a path after a slash, a long pattern of a rule after a slash or a colon. In the frame, a long class name runs out of its card.
- **A count of zero has no warning colour.** The frame writes the count of "partly run" in amber and the count of "never run" in red. The App does so only when there is such a line.
- **The verdict of the coverage has three looks:** "Covered" in green with a check mark, "Not covered" in red with a cross, "No verdict" in amber with a triangle. The frame shows "No verdict" only.
- **A chart shows what is missing.** Its line breaks where samples are missing, and a sample with no neighbour is a dot. The four charts share one scale of time. Values from 10,000 are written in short, like 100K.
- **An hour that failed says why,** in a row of its own. A dash stands for a time or a size that the report does not have. An hour that was already in the App is not pulled again, so its Sync is a dash.
- **Every tab says when it has nothing to show:** "This replay has no rule. Every difference is a Mismatch.", "Coverage was not measured in this replay.", "The report has no samples of memory or disk."
- **A narrow window still works.** The table of rules keeps 920 px and scrolls sideways in its card. Under 840 px the charts stand under each other. On a narrow page the source goes under the two lists.

## Work on the pages

Start the App as above. Then, in a second terminal:

```bash
cd replay-app/frontend
```

```bash
npm install
```

```bash
npm run dev
```

Open http://localhost:5173. A change in a page shows at once. The calls to `/api` go on to the App on port 8080.

`npm run build` checks the types and builds the pages. `npm run lint` checks the code. `npm test` runs the specs of the pages.

## Tests

```bash
./gradlew :replay-app-backend:test
```

The backend has 114 specs. One of them starts the whole App, starts a replay of 2 made-up hours over HTTP and reads the report. The specs need no Node, and they run with `./gradlew build` too.

The program that starts npm has 29 specs. They need no Node either, and they run with `./gradlew build` too.

```bash
./gradlew :replay-app-backend:frontendTest
```

The pages have 486 specs. They show a page with the sample data of the design, use it as a user would, and check what is on it. They need Node but no running App. They are not a part of `./gradlew build`, so that a build needs no Node.

## What the demo is built with

| Part | Library | Why |
|---|---|---|
| Endpoints | Tapir on Netty, with Circe | An endpoint is described once. The server and the API page come from that description |
| Database | plain JDBC, HikariCP, Flyway, H2 | A small pool, and the tables are made by numbered SQL files. Another database needs another URL and its driver |
| Settings | Typesafe Config | The same as in the framework |
| Logging | SLF4J | Netty, HikariCP and Flyway log through it |
| Pages | React, React Router, TanStack Query, Vite, TypeScript | TanStack Query asks the App again every few seconds. That is the whole live update |
| Look of the pages | Plain CSS, one file for each component (CSS modules) | The design gives fixed values. No CSS framework and no chart library is needed for them |
| Fonts | Inter and JetBrains Mono, from the Fontsource packages. Both have the SIL Open Font License | The fonts of the design, served by the App itself |
| Specs of the pages | Vitest, Testing Library, jsdom | A page is shown without a browser and without a running App |

The framework uses none of the new libraries. They are in `gradle/libs.versions.toml` under a comment.

## The rules of this repository

The constraints in [docs/0-requirements.md, section 6](../docs/0-requirements.md#6-constraints) are written for the framework, because the framework moves into the main repository. The demo keeps the ones that the build checks, and not all of the others:

- **Kept:** Scala 2.13, Gradle with the wrapper, JDK 21, Scalafmt, and no compiler warning.
- **Not kept:** the pages are TypeScript (C1). The libraries above are not on the list (C3). The parts are wired by hand in `ReplayApp.scala`, not by Guice. The specs use one fake that is written by hand, `FakeChildJvm`.

The four data rules hold in the demo too:

1. **Recorded production data never leaves the App.** The demo holds made-up data only. Its folder must be outside any repository. The App itself reads no recorded run. It shows counts, hour keys, run ids and the report as the framework wrote it. In that report, a value of a recorded field is there only when the field is on the allowlist of the adapter. Every other field shows its type, like string(20). The tab Coverage shows the source of the code that the replay measures, as the report holds it. That is code, not a recorded run. The App keeps the report in no database and writes it to no log.
2. **Logins live only in the environment.** The App has one login, for its database. The tab Resources lists the seven settings that the framework writes into its report. None of them is a login.
3. **No guard is weakened.** Every replay runs the pre-checks of the framework. A Mismatch is shown as a Mismatch.
4. **The production classpath of MPBE must not load fakes.** The demo has no MPBE. Its image is built from test code of the framework only.

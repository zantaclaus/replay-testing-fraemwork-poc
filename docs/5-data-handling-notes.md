# 5. Notes: how the system handles data

A short reminder of how data moves from the warehouse to the laptop, and how long it stays.

## 5.1 What happens with 1 TB in the warehouse

- All of it crosses the network **once**. It does not land on disk as 1 TB: it is compressed on arrival, to roughly 100 to 200 GB (5 to 10 times smaller; synthetic data gave 5.5x).
- The window is cut into **hours**. 14 days is 336 hours. Each hour is pulled on its own, and at most 4 hours at the same time.
- Queries for one hour, on one connection, one after another:
  1. List the run ids of the hour (small: only `run_id` and `created_at`).
  2. Per batch of 2,000 run ids: one query for task rows, one for call rows.
- Every query filters on `datadate`, `hour` and the agent name. Nothing is sorted or grouped on the server.
- Uncompressed rows never touch the disk. One batch sits in memory, compressed (about 100 MB).
- A first pull of 14 days takes about 7.6 hours by the warehouse model. It can be resumed, and hours already on disk are not pulled again.

Weak points:

- The size estimate is made once, before the pull. It is not re-checked during a session, so a first large pull can exceed the cap if payloads compress badly. **Sync one day first and read the real ratio from the log.**
- The pre-check runs one small count query per hour before the pull starts.

## 5.2 JDBC streaming and normal fetch

| | Normal fetch | Streaming (what we use) |
|---|---|---|
| What the driver does | Reads the whole result into memory, then returns | Returns at once; each `next()` reads one row from the network |
| Memory | The whole result (about 500 MB per batch) | One row |
| The connection while reading | Free | Busy until the result is read or closed |
| A slow client | No effect | The server waits and may time out |

- Setting: `replay.warehouse.streamRows` (default true). Code: `JdbcWarehouseRepository.query`.
- Each sync worker has one connection and runs one query at a time, so the busy connection costs nothing.
- **Not yet confirmed on a real warehouse.** If a sync worker's heap climbs toward 1 GB, streaming is not taking effect.

## 5.3 Gzip per payload

- Each JSON payload is compressed the moment its row arrives, into its own small gzip block.
- A recorded run is written as one line made of such blocks placed back to back. Gzip blocks placed back to back are still one valid gzip file.
- What that gives:
  - `gunzip -c runs.jsonl.gz` shows plain JSON, one line per run.
  - Nothing is compressed twice.
  - `runs.idx` holds each run's position, so one run can be read alone (this is why `replayRun` takes seconds).
- Why gzip: it is in the JDK (no extra library), and the files can be inspected with standard tools.
- What it costs: slower and weaker than zstd, and INPUT and OUTPUT states are both stored in full although they are nearly the same.
- If disk becomes the limit: zstd, or storing OUTPUT as a difference from INPUT. Neither is built.

## 5.4 How long data stays on the laptop

The fetched data stays so that it can be replayed again without pulling. It is deleted 7 days after its last use, and only when a replay command next starts.

| What | Deleted when |
|---|---|
| A half-built pack | At once, when the hour's sync ends, fails or is interrupted |
| A pack | 7 days after it was last replayed |
| A pack, when the store is full | When a new session needs room: oldest hours it does not need go first |
| A pack, with `-Preplay.retain=none` | Right after that hour's replay |
| Session results and reports | 7 days after the session |
| Anything | On request, with `replayClean` |

Example: a run on 28 November pulls 2 GB.

- About 0.4 GB lands on disk and stays after the run.
- Replaying those hours again restarts the 7-day clock.
- If they are not touched again, they are due from 5 December, and are deleted the next time a replay command runs for that agent.
- If the tool is never run again, they stay on disk.

Limits:

- There is no background cleanup. Deletion only happens when a command starts.
- Cleanup covers the agent named in the command, not other agents' packs.
- For a hard "gone after N days" rule, use `retain=none` or schedule `replayClean`.

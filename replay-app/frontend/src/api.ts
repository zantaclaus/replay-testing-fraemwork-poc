// The JSON of the App's API. The backend holds the same shapes in replay/app/http/Views.scala.

export type ReplayState = 'queued' | 'pulling' | 'replaying' | 'done' | 'failed'

// The four verdicts of a recorded run: Match, Expected difference, Mismatch, Couldn't replay.
export type Verdict = 'match' | 'expected' | 'mismatch' | 'couldnt'

export type Image = {
  reference: string
  repository: string
  tag: string
  digest: string
  pushedAt: string
}

export type Handlers = {
  image: string
  digest: string
  handlers: string[]
}

// The count of each verdict: Match, Expected difference, Mismatch, Couldn't replay.
export type Counts = {
  runs: number
  match: number
  expected: number
  mismatch: number
  couldnt: number
}

export type Replay = {
  id: string
  handler: string
  image: { repository: string; tag: string; digest: string }
  // Times in the production zone, like 2026-12-01T00:00. `to` is the hour after the last one.
  from: string
  to: string
  zone: string
  hours: number
  state: ReplayState
  // Set while the replay runs. While it pulls, `of` is the count of the hours that were missing.
  // While it replays, `of` is the count of all hours of the time range.
  hoursSoFar: { done: number; of: number } | null
  failure: string | null
  // The user who started the replay. A replay from before the App kept the name has none.
  startedBy: string | null
  createdAt: string
  startedAt: string | null
  finishedAt: string | null
  totals: Counts | null
}

export type Progress = {
  hoursTotal: number
  hoursPulled: number
  hoursReplayed: number
  runsToReplay: number | null
  runsReplayed: number
  soFar: Counts
}

// One difference between a recorded run and its replay. `scope` is state or call.
// `recorded` and `replayed` hold a value only for a field on the allowlist. Every other field shows its type,
// like string(20). A side that has nothing is null.
export type Difference = {
  scope: string
  path: string
  kind: string
  recorded: string | null
  replayed: string | null
  // The approved rule that covers the difference, when there is one.
  ruleId: string | null
}

// The runs that share a verdict and a reason. `firstHour` and `lastHour` are hours like 2026120100.
// `differences` are those of the first run of the group. `runIds` are the run ids that the report kept.
export type Group = {
  verdict: string
  reasonKind: string
  reason: string
  runs: number
  firstHour: string
  lastHour: string
  differences: Difference[]
  runIds: string[]
}

// A rule of the comparison. `hits` counts the runs that an approved rule covered.
// `proposedHits` counts the runs that a proposed rule would cover.
export type Rule = {
  id: string
  kind: string
  status: string
  pattern: string
  reason: string
  hits: number
  proposedHits: number
}

// One hour of the time range, like 2026120100. `failure` is set when the hour is not done.
export type ReportHour = {
  hour: string
  done: boolean
  failure: string | null
  counts: Counts
  syncMs: number
  replayMs: number
  rawBytes: number
  packBytes: number
  peakHeapMb: number
}

export type Gap = {
  className: string
  sourceFile: string
  line: number
  kind: string
}

// One source file of the code that the replay measures, with the numbers of its lines by what the runs did with them.
export type SourceFile = {
  path: string
  covered: number[]
  partlyRun: number[]
  neverRun: number[]
  source: string[]
}

export type Coverage = {
  verdict: string
  why: string[]
  measured: boolean
  classes: number
  lines: number
  coveredLines: number
  gapCount: number
  gaps: Gap[]
  files: SourceFile[]
}

// One measure over the time of the replay step. `t` is seconds since the first sample of the report.
// Two points that are more than `gapSeconds` apart have missing samples between them.
export type Series = {
  key: string
  title: string
  unit: string
  peak: number
  gapSeconds: number
  points: { t: number; v: number }[]
}

// The report of a replay that is done. `page` is where the App serves the same report as the page of the framework.
export type Report = {
  totals: Counts
  groups: Group[]
  rules: Rule[]
  hours: ReportHour[]
  coverage: Coverage
  resources: Series[]
  timings: { wallMs: number; syncMs: number; replayMs: number }
  settings: Record<string, string>
  page: string
}

// Where a waiting replay stands. `position` 1 is the next replay to start. `busy` of the `workers` run a replay now.
export type QueuePlace = {
  position: number
  workers: number
  busy: number
}

// `queue` is set while the replay waits, and `progress` while it runs.
// `failedPartWay` is set once it has failed: false when it stopped before the first run,
// true when it stopped after the replay of an hour had started.
// A replay that is done has a report. The page asks for it on its own: see getReport.
export type ReplayStatus = {
  replay: Replay
  queue: QueuePlace | null
  progress: Progress | null
  failedPartWay: boolean | null
}

// What the pages must know about the App: the zone of a time range, how long a range can be, and who uses them.
export type Settings = {
  zone: string
  maxHours: number
  user: { name: string }
}

export type StartReplay = {
  image: string
  handler: string
  from: string
  to: string
}

// Every error of the API is JSON with a message in plain words. That message is what the page shows.
async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(path, init)
  if (!response.ok) {
    let message = `The App answered with status ${response.status}.`
    try {
      const body: unknown = await response.json()
      if (typeof body === 'object' && body !== null && 'message' in body && typeof body.message === 'string') {
        message = body.message
      }
    } catch {
      // The answer was not JSON. The status is all there is to tell.
    }
    throw new Error(message)
  }
  return (await response.json()) as T
}

export function getSettings(): Promise<Settings> {
  return request<Settings>('/api/settings')
}

export function listImages(): Promise<Image[]> {
  return request<Image[]>('/api/images')
}

export function listHandlers(image: string): Promise<Handlers> {
  return request<Handlers>(`/api/handlers?image=${encodeURIComponent(image)}`)
}

export function listReplays(): Promise<Replay[]> {
  return request<Replay[]>('/api/replays')
}

export function getReplay(id: string): Promise<ReplayStatus> {
  return request<ReplayStatus>(`/api/replays/${encodeURIComponent(id)}`)
}

// The report of a replay that is done. The App has none for a replay in any other state.
export function getReport(id: string): Promise<Report> {
  return request<Report>(`/api/replays/${encodeURIComponent(id)}/report`)
}

export function startReplay(body: StartReplay): Promise<Replay> {
  return request<Replay>('/api/replays', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })
}

export function hasEnded(state: ReplayState): boolean {
  return state === 'done' || state === 'failed'
}

// While a replay waits or runs, a page asks the App again this often: every 5 seconds.
export const refreshMs = 5000

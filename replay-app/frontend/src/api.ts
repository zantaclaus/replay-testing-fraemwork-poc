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

export type Group = {
  verdict: string
  reasonKind: string
  reason: string
  runs: number
  share: number
  firstHour: string
  lastHour: string
}

export type Report = {
  groups: Group[]
  coverage: { verdict: string; why: string[]; measured: boolean; lines: number; coveredLines: number }
  page: string
}

// Where a waiting replay stands. `position` 1 is the next replay to start. `busy` of the `workers` run a replay now.
export type QueuePlace = {
  position: number
  workers: number
  busy: number
}

// `queue` is set while the replay waits, `progress` while it runs, and `report` once it is done.
// `failedPartWay` is set once it has failed: false when it stopped before the first run,
// true when it stopped after the replay of an hour had started.
export type ReplayStatus = {
  replay: Replay
  queue: QueuePlace | null
  progress: Progress | null
  failedPartWay: boolean | null
  report: Report | null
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

import type { Counts, Replay, ReplayState } from './api.ts'

// The fixed words of the App. A page never makes up its own word for a state or a verdict.
export const stateWords: Record<ReplayState, string> = {
  queued: 'Queued',
  pulling: 'Pulling data',
  replaying: 'Replaying',
  done: 'Done',
  failed: 'Failed',
}

export const verdictWords: Record<string, string> = {
  match: 'Match',
  expected: 'Expected difference',
  mismatch: 'Mismatch',
  couldnt: "Couldn't replay",
}

// The verdicts in the order of the report, with the count of each.
export function verdictRows(counts: Counts): { verdict: string; runs: number }[] {
  return [
    { verdict: 'match', runs: counts.match },
    { verdict: 'expected', runs: counts.expected },
    { verdict: 'mismatch', runs: counts.mismatch },
    { verdict: 'couldnt', runs: counts.couldnt },
  ]
}

const months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']

export function count(value: number): string {
  return value.toLocaleString('en-US')
}

export function share(part: number, whole: number): string {
  return whole > 0 ? `${((part * 100) / whole).toFixed(2)}%` : '0.00%'
}

// An instant of the API, like 2026-12-10T16:48:14Z, in the time zone of the reader.
export function localTime(instant: string | null): string {
  if (instant === null) return ''
  return new Date(instant).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' })
}

// A time of a time range, like 2026-12-01T00:00. It is shown as it is: it belongs to the production zone.
export function rangeTime(time: string): string {
  const [date, clock] = time.split('T')
  const [year, month, day] = date.split('-').map(Number)
  return `${day} ${months[month - 1]} ${year} ${clock}`
}

// An hour as the framework writes it, like 2026120100.
export function hourKey(key: string): string {
  return rangeTime(`${key.slice(0, 4)}-${key.slice(4, 6)}-${key.slice(6, 8)}T${key.slice(8, 10)}:00`)
}

export function timeRange(replay: Replay): string {
  const hours = replay.hours === 1 ? '1 hour' : `${count(replay.hours)} hours`
  return `${rangeTime(replay.from)} to ${rangeTime(replay.to)} ${replay.zone} (${hours})`
}

// sha256:aa84cf75ab9c… is enough to tell two builds apart.
export function shortDigest(digest: string): string {
  const [algorithm, hex] = digest.split(':')
  return hex === undefined ? digest : `${algorithm}:${hex.slice(0, 12)}`
}

export function duration(from: string | null, to: string | null): string {
  if (from === null || to === null) return ''
  const seconds = Math.max(0, Math.round((new Date(to).getTime() - new Date(from).getTime()) / 1000))
  const minutes = Math.floor(seconds / 60)
  return minutes > 0 ? `${minutes} min ${seconds % 60} s` : `${seconds} s`
}

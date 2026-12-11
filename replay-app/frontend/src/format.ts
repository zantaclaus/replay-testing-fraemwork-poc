import type { Counts, ReplayState, Verdict } from './api.ts'

// The fixed words of the App. A page never makes up its own word for a state or a verdict.
export const stateWords: Record<ReplayState, string> = {
  queued: 'Queued',
  pulling: 'Pulling data',
  replaying: 'Replaying',
  done: 'Done',
  failed: 'Failed',
}

export const verdictWords: Record<Verdict, string> = {
  match: 'Match',
  expected: 'Expected difference',
  mismatch: 'Mismatch',
  couldnt: "Couldn't replay",
}

// The verdicts in the order that every page shows them.
export const verdicts: Verdict[] = ['match', 'expected', 'mismatch', 'couldnt']

// The word for a verdict that a report names. A name that the pages do not know is shown as it is.
export function verdictWord(verdict: string): string {
  return Object.hasOwn(verdictWords, verdict) ? verdictWords[verdict as Verdict] : verdict
}

// The verdicts in the order of the report, with the count of each.
export function verdictRows(counts: Counts): { verdict: Verdict; runs: number }[] {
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

// A count with its word, like 1 run or 1,310 runs.
export function plural(value: number, word: string): string {
  return `${count(value)} ${value === 1 ? word : `${word}s`}`
}

// The pieces of a name, each one up to and with one of the given separators: "replay.", "fixture." and
// "PricingAgent" for a class name and a dot. A page lets a long name go on in the next line between two pieces,
// so that it breaks where a reader would break it.
export function piecesAfter(text: string, separators: string): string[] {
  const pieces: string[] = []
  let start = 0
  for (let index = 0; index < text.length; index += 1) {
    if (separators.includes(text[index])) {
      pieces.push(text.slice(start, index + 1))
      start = index + 1
    }
  }
  if (start < text.length) pieces.push(text.slice(start))
  return pieces
}

// A large count in short, like 120K or 1.50M. A count under 100,000 is written in full.
export function compact(value: number): string {
  // 999,500 is the first count that would read 1000K.
  if (value >= 999_500) return `${(value / 1e6).toFixed(2)}M`
  if (value >= 100_000) return `${(value / 1e3).toFixed(0)}K`
  return count(value)
}

// How long something took, like 56.9 s, 17.0 min or 1.2 h.
export function duration(ms: number): string {
  if (ms >= 3_600_000) return `${(ms / 3_600_000).toFixed(1)} h`
  if (ms >= 90_000) return `${(ms / 60_000).toFixed(1)} min`
  return `${(ms / 1000).toFixed(1)} s`
}

// A size in MB with one digit after the point, like 249.4 MB or 6,660.7 MB.
export function megabytes(bytes: number): string {
  const megabyte = 1024 * 1024
  return `${(bytes / megabyte).toLocaleString('en-US', { minimumFractionDigits: 1, maximumFractionDigits: 1 })} MB`
}

// A time on the axis of a chart, counted from its start: 5:00 is five minutes, 1:30:00 is an hour and a half.
export function chartTime(seconds: number): string {
  const whole = Math.round(seconds)
  const hours = Math.floor(whole / 3600)
  const minutes = Math.floor((whole % 3600) / 60)
  const two = (value: number) => String(value).padStart(2, '0')
  return hours > 0 ? `${hours}:${two(minutes)}:${two(whole % 60)}` : `${minutes}:${two(whole % 60)}`
}

// The share of a part, like 98.54%. A share under 0.1% gets one more digit, like 0.039%,
// so that a few runs among many still show.
export function share(part: number, whole: number): string {
  if (part <= 0 || whole <= 0) return '0%'
  const percentage = (part * 100) / whole
  return `${percentage < 0.1 ? percentage.toFixed(3) : percentage.toFixed(2)}%`
}

// A time of a time range, like 2026-12-01T00:00, as 1 Dec 2026, 00:00.
// It is shown as it is: it belongs to the production zone.
export function rangeTime(time: string): string {
  const [date, clock] = time.split('T')
  const [year, month, day] = date.split('-').map(Number)
  return `${day} ${months[month - 1]} ${year}, ${clock}`
}

// A time of a time range without its year, like 8 Dec 00:00. The list of replays is short on space.
function shortRangeTime(time: string): string {
  const [date, clock] = time.split('T')
  const [, month, day] = date.split('-').map(Number)
  return `${day} ${months[month - 1]} ${clock}`
}

// The time range of a replay in the list, like 8 Dec 00:00 – 9 Dec 00:00. It belongs to the production zone.
export function shortRange(from: string, to: string): string {
  return `${shortRangeTime(from)} – ${shortRangeTime(to)}`
}

// The parts of an instant of the API, like 2026-12-10T08:42:00Z. They are in the time zone of the reader,
// unless another zone is named.
function instantParts(instant: string, timeZone?: string): { day: string; year: string; clock: string } {
  const parts = new Intl.DateTimeFormat('en-GB', {
    timeZone,
    year: 'numeric',
    month: 'numeric',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  }).formatToParts(new Date(instant))
  const part = (type: Intl.DateTimeFormatPartTypes) => parts.find((found) => found.type === type)?.value ?? ''
  return {
    day: `${Number(part('day'))} ${months[Number(part('month')) - 1]}`,
    year: part('year'),
    clock: `${part('hour')}:${part('minute')}`,
  }
}

// An instant in the list of replays, like 10 Dec, 09:45. The list is short on space, so the year is left out.
export function shortTime(instant: string, timeZone?: string): string {
  const { day, clock } = instantParts(instant, timeZone)
  return `${day}, ${clock}`
}

// An instant with its year, like 10 Dec 2026, 08:42.
export function fullTime(instant: string, timeZone?: string): string {
  const { day, year, clock } = instantParts(instant, timeZone)
  return `${day} ${year}, ${clock}`
}

// An hour as the framework writes it, like 2026120100. It belongs to the production zone, and is shown as it is.
export function hourKey(key: string): string {
  return rangeTime(`${key.slice(0, 4)}-${key.slice(4, 6)}-${key.slice(6, 8)}T${key.slice(8, 10)}:00`)
}

// The time of day of such an hour, like 00:00.
export function hourClock(key: string): string {
  return `${key.slice(8, 10)}:00`
}

// The day of such an hour, like 1 Dec.
export function hourDay(key: string): string {
  return `${Number(key.slice(6, 8))} ${months[Number(key.slice(4, 6)) - 1]}`
}

// How long a time range is, like 1 hour or 24 hours.
export function hourCount(hours: number): string {
  return hours === 1 ? '1 hour' : `${count(hours)} hours`
}

// The two ends of a digest, like c41a…2e9b. The list of replays has room for no more.
export function digestEnds(digest: string): string {
  const hex = digest.includes(':') ? digest.slice(digest.indexOf(':') + 1) : digest
  return hex.length > 8 ? `${hex.slice(0, 4)}…${hex.slice(-4)}` : hex
}

// A digest with its two ends only, like sha256:c41a…2e9b. That is enough to tell two builds apart.
export function shortDigest(digest: string): string {
  const colon = digest.indexOf(':')
  return colon < 0 ? digestEnds(digest) : `${digest.slice(0, colon + 1)}${digestEnds(digest)}`
}

// The first letters of the first and the last word of a name, like AT for Alex Tan.
export function initials(name: string): string {
  const words = name.split(/\s+/).filter((word) => word !== '')
  const picked = words.length > 1 ? [words[0], words[words.length - 1]] : words
  return picked.map((word) => Array.from(word)[0].toUpperCase()).join('')
}

// How much of a whole is done, as a whole number from 0 to 100.
export function percent(done: number, of: number): number {
  return of > 0 ? Math.min(100, Math.max(0, Math.round((done * 100) / of))) : 0
}

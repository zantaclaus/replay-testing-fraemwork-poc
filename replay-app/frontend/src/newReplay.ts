import type { Image } from './api.ts'

// The rules of the page New replay, apart from its look: which images a search shows,
// what the time range is, and what the line under Start says.

// The four fields of a time range: two dates like 2026-12-01 and two hours like 00. An empty text is a field
// that is not set.
export type RangeFields = {
  startDate: string
  startHour: string
  endDate: string
  endHour: string
}

export const noRange: RangeFields = { startDate: '', startHour: '', endDate: '', endHour: '' }

// The hours that a day offers: 00 to 23.
export const dayHours: string[] = Array.from({ length: 24 }, (_, hour) => String(hour).padStart(2, '0'))

// The fields of a time range of the App, like 2026-12-01T00:00 to 2026-12-02T00:00.
export function fieldsOf(from: string, to: string): RangeFields {
  const [startDate, startClock = ''] = from.split('T')
  const [endDate, endClock = ''] = to.split('T')
  return { startDate, startHour: startClock.slice(0, 2), endDate, endHour: endClock.slice(0, 2) }
}

// A time range with all four fields set: its two ends as the App takes them, and the hours from one to the other.
export type Range = {
  from: string
  to: string
  hours: number
}

export function rangeOf(fields: RangeFields): Range | null {
  const { startDate, startHour, endDate, endHour } = fields
  if (startDate === '' || startHour === '' || endDate === '' || endHour === '') return null
  const from = `${startDate}T${startHour}:00`
  const to = `${endDate}T${endHour}:00`
  // The App counts the hours on the clock of the production zone, so both ends are read the same way here.
  const hours = Math.round((Date.parse(`${to}:00Z`) - Date.parse(`${from}:00Z`)) / 3_600_000)
  return Number.isFinite(hours) ? { from, to, hours } : null
}

// The day and the hour that it is now in a time zone, like 2026-12-10 and 2026-12-10T10:00.
// A zone that the browser does not know gives nothing: then only the App checks the end of a time range.
export function zoneNow(zone: string, now: Date): { today: string; currentHour: string } | null {
  try {
    const parts = new Intl.DateTimeFormat('en-GB', {
      timeZone: zone,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      hourCycle: 'h23',
    }).formatToParts(now)
    const part = (type: Intl.DateTimeFormatPartTypes) => parts.find((found) => found.type === type)?.value ?? ''
    const today = `${part('year')}-${part('month')}-${part('day')}`
    return { today, currentHour: `${today}T${part('hour')}:00` }
  } catch {
    return null
  }
}

// An image shows when the search text is a part of its name, its tag or its digest. Capital letters do not count.
export function matchesSearch(image: Image, search: string): boolean {
  const wanted = search.trim().toLowerCase()
  return wanted === '' || `${image.repository} ${image.tag} ${image.digest}`.toLowerCase().includes(wanted)
}

export const readyHint = 'Ready to start.'

// The longest time range, in days when it is a whole count of days.
function longest(maxHours: number): string {
  if (maxHours % 24 !== 0) return maxHours === 1 ? '1 hour' : `${maxHours} hours`
  return maxHours === 24 ? '1 day' : `${maxHours / 24} days`
}

// The line under Start. It names the first thing that is still missing. Start works only when it is `readyHint`.
// The last two rules are the App's own, with the App's words, so that the user reads them before Start.
export function hintOf(form: {
  imagePicked: boolean
  // The task handlers of the picked image, once the App has found them.
  handlers: string[] | undefined
  handler: string | null
  range: Range | null
  maxHours: number | undefined
  currentHour: string | undefined
}): string {
  if (!form.imagePicked) return 'Pick an image.'
  if (form.handlers !== undefined && form.handlers.length === 0) return 'This image has no task handler.'
  if (form.handler === null || form.handlers === undefined || !form.handlers.includes(form.handler)) {
    return 'Pick a task handler.'
  }
  if (form.range === null) return 'Set a start and an end.'
  if (form.range.hours <= 0) return 'The end must be after the start.'
  if (form.maxHours !== undefined && form.range.hours > form.maxHours) {
    return `The time range can be ${longest(form.maxHours)} at most.`
  }
  if (form.currentHour !== undefined && form.range.to > form.currentHour) {
    return 'The time range must end before the current hour.'
  }
  return readyHint
}

import type { QueuePlace, ReplayState } from './api.ts'
import { count } from './format.ts'

// The rules of the page of one replay. They are plain functions, so that they can be tested without a page.

// The steps of a replay, in their order. A failed replay shows no steps.
const phases = ['queued', 'pulling', 'replaying', 'done'] as const

export type Phase = (typeof phases)[number]

// A state in which the page still changes: the replay waits or runs.
export type OpenState = Exclude<ReplayState, 'done' | 'failed'>

export type PhaseStep = {
  phase: Phase
  // Where the step stands: the replay has passed it, is in it now, or has not reached it yet.
  at: 'passed' | 'current' | 'ahead'
}

export function phaseSteps(state: OpenState): PhaseStep[] {
  const current = phases.indexOf(state)
  return phases.map((phase, index) => ({
    phase,
    at: index < current ? 'passed' : index === current ? 'current' : 'ahead',
  }))
}

// A bar of hours has this many pieces at most. A longer time range shares the pieces between its hours.
export const maxSegments = 72

// One piece of a bar of hours: an hour that is done, the hour in progress, or an hour that is still to come.
export type Segment = 'done' | 'current' | 'rest'

// The pieces of a bar of hours: first the hours that are done, then the hour in progress, then the rest.
export function segments(done: number, total: number): Segment[] {
  if (total <= 0) return []
  const pieces = Math.min(total, maxSegments)
  const reached = Math.min(Math.max(done, 0), total)
  // The bar is full only when every hour is done. Rounding must not fill the last piece before that.
  const filled = reached === total ? pieces : Math.min(pieces - 1, Math.round((reached / total) * pieces))
  return Array.from({ length: pieces }, (_, index) => (index < filled ? 'done' : index === filled ? 'current' : 'rest'))
}

// What a waiting replay tells about its place in line.
export function queueLine(queue: QueuePlace): string {
  if (queue.position <= 1 && queue.busy < queue.workers) return 'Next in line. It starts in a few seconds.'
  const workers = queue.workers === 1 ? 'worker is' : 'workers are'
  return `Position ${count(queue.position)} in the queue. ${count(queue.busy)} of ${count(queue.workers)} ${workers} busy.`
}

// How many of the missing hours are pulled, after the number itself: "9" is followed by " of 20 missing hours pulled".
export function pulledOf(missing: number): string {
  return ` of ${count(missing)} missing ${missing === 1 ? 'hour' : 'hours'} pulled`
}

// How many hours of the time range were in the App before the pull started.
export function alreadyThere(hours: number, missing: number): string {
  const there = Math.max(hours - missing, 0)
  if (missing <= 0) {
    const all = hours === 1 ? 'The hour was' : `All ${count(hours)} hours were`
    return `${all} already in the app. There is nothing to pull.`
  }
  if (there === 0) return 'No hour was in the app yet.'
  return `${count(there)} of ${count(hours)} hours ${there === 1 ? 'was' : 'were'} already in the app.`
}

// What a failed replay means for its result. The App knows whether the replay of an hour had started.
// It does not know what must be fixed: the reason above this line says that.
export function failedLine(partWay: boolean | null): string {
  const next = 'Fix the cause, then replay again.'
  if (partWay === null) return next
  return partWay
    ? `It stopped part way, so it has no report. ${next}`
    : `It stopped before the first run, so nothing was replayed. ${next}`
}

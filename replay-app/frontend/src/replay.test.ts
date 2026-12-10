import { describe, expect, it } from 'vitest'
import { alreadyThere, failedLine, maxSegments, phaseSteps, pulledOf, queueLine, segments } from './replay.ts'
import type { Segment } from './replay.ts'

// How many pieces of each kind a bar has, in the order done, current, rest.
function kinds(bar: Segment[]): [number, number, number] {
  const of = (kind: Segment) => bar.filter((piece) => piece === kind).length
  return [of('done'), of('current'), of('rest')]
}

describe('phaseSteps', () => {
  it('has the four steps in their order', () => {
    expect(phaseSteps('queued').map((step) => step.phase)).toEqual(['queued', 'pulling', 'replaying', 'done'])
  })

  it('marks the step of the replay, the steps before it and the steps after it', () => {
    expect(phaseSteps('queued').map((step) => step.at)).toEqual(['current', 'ahead', 'ahead', 'ahead'])
    expect(phaseSteps('pulling').map((step) => step.at)).toEqual(['passed', 'current', 'ahead', 'ahead'])
    expect(phaseSteps('replaying').map((step) => step.at)).toEqual(['passed', 'passed', 'current', 'ahead'])
  })
})

describe('segments', () => {
  it('has one piece for each hour: the hours that are done, the hour in progress, then the rest', () => {
    const bar = segments(9, 20)
    expect(bar).toHaveLength(20)
    expect(bar.slice(0, 9)).toEqual(Array(9).fill('done'))
    expect(bar[9]).toBe('current')
    expect(bar.slice(10)).toEqual(Array(10).fill('rest'))
  })

  it('starts with the first hour in progress', () => {
    expect(kinds(segments(0, 24))).toEqual([0, 1, 23])
  })

  it('is full when every hour is done, with no hour in progress', () => {
    expect(kinds(segments(24, 24))).toEqual([24, 0, 0])
    expect(kinds(segments(1, 1))).toEqual([1, 0, 0])
  })

  it('shares its pieces between the hours of a long time range', () => {
    expect(segments(0, 336)).toHaveLength(maxSegments)
    expect(kinds(segments(168, 336))).toEqual([36, 1, 35])
    // One hour of 336 is less than half a piece.
    expect(kinds(segments(1, 336))).toEqual([0, 1, 71])
  })

  it('is not full before the last hour is done', () => {
    expect(kinds(segments(335, 336))).toEqual([71, 1, 0])
    expect(kinds(segments(336, 336))).toEqual([72, 0, 0])
  })

  it('has no piece when there is no hour, and stays inside its ends', () => {
    expect(segments(0, 0)).toEqual([])
    expect(kinds(segments(30, 24))).toEqual([24, 0, 0])
    expect(kinds(segments(-3, 24))).toEqual([0, 1, 23])
  })
})

describe('queueLine', () => {
  it('tells the position and how many workers are busy, as the design does', () => {
    expect(queueLine({ position: 2, workers: 4, busy: 4 })).toBe('Position 2 in the queue. 4 of 4 workers are busy.')
    expect(queueLine({ position: 3, workers: 4, busy: 3 })).toBe('Position 3 in the queue. 3 of 4 workers are busy.')
  })

  it('says worker for the one worker of the demo', () => {
    expect(queueLine({ position: 2, workers: 1, busy: 1 })).toBe('Position 2 in the queue. 1 of 1 worker is busy.')
  })

  it('says that the replay is next when it is the first in line and a worker is free', () => {
    expect(queueLine({ position: 1, workers: 1, busy: 0 })).toBe('Next in line. It starts in a few seconds.')
    expect(queueLine({ position: 1, workers: 4, busy: 3 })).toBe('Next in line. It starts in a few seconds.')
  })

  it('does not promise a start in seconds while every worker is busy', () => {
    expect(queueLine({ position: 1, workers: 1, busy: 1 })).toBe('Position 1 in the queue. 1 of 1 worker is busy.')
  })
})

describe('pulledOf', () => {
  it('follows the number of pulled hours', () => {
    expect(pulledOf(20)).toBe(' of 20 missing hours pulled')
    expect(pulledOf(1)).toBe(' of 1 missing hour pulled')
  })
})

describe('alreadyThere', () => {
  it('tells how many hours were in the App before the pull, as the design does', () => {
    expect(alreadyThere(48, 20)).toBe('28 of 48 hours were already in the app.')
    expect(alreadyThere(24, 23)).toBe('1 of 24 hours was already in the app.')
  })

  it('says so when no hour was there', () => {
    expect(alreadyThere(24, 24)).toBe('No hour was in the app yet.')
    expect(alreadyThere(1, 1)).toBe('No hour was in the app yet.')
  })

  it('says so when no hour was missing', () => {
    expect(alreadyThere(24, 0)).toBe('All 24 hours were already in the app. There is nothing to pull.')
    expect(alreadyThere(1, 0)).toBe('The hour was already in the app. There is nothing to pull.')
  })
})

describe('failedLine', () => {
  it('says that nothing was replayed when the replay stopped before its first run', () => {
    expect(failedLine(false)).toBe(
      'It stopped before the first run, so nothing was replayed. Fix the cause, then replay again.',
    )
  })

  it('does not say so when the replay stopped part way', () => {
    expect(failedLine(true)).toBe('It stopped part way, so it has no report. Fix the cause, then replay again.')
  })

  it('says only what to do when the App did not tell where the replay stopped', () => {
    expect(failedLine(null)).toBe('Fix the cause, then replay again.')
  })
})

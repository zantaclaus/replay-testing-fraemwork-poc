import { describe, expect, it } from 'vitest'
import type { Group, Report, ReportHour, Rule } from './api.ts'
import {
  axisValue,
  barTip,
  bySize,
  chartLabel,
  coverageLine,
  differenceRow,
  filterGroups,
  groupCounts,
  groupHours,
  groupKey,
  groupsFooter,
  hourRow,
  hoursTotal,
  lineCounts,
  manyDays,
  notAMatchChart,
  ruleHits,
  runIdsTitle,
  signOff,
  tabCount,
  tabForKey,
  tabOf,
  timeAndMemory,
  verdictBar,
  verdictBarLabel,
  verdictTiles,
  whyNoDifferences,
  whySentence,
} from './report.ts'
import { sampleDoneId, sampleReport } from './test/sample.ts'

// The report of the frames "Report": 120,000 runs of 24 hours, six groups, three rules.
const sample = sampleReport(sampleDoneId)

function withReport(changed: Partial<Report>): Report {
  return { ...sample, ...changed }
}

// One hour of a report, with this many runs that are an Expected difference, a Mismatch and a Couldn't replay.
function hour(key: string, expected = 0, mismatch = 0, couldnt = 0, done = true): ReportHour {
  return {
    hour: key,
    done,
    failure: done ? null : 'the worker stopped',
    counts: { runs: 1000, match: 1000 - expected - mismatch - couldnt, expected, mismatch, couldnt },
    syncMs: 0,
    replayMs: 60_000,
    rawBytes: 0,
    packBytes: 0,
    peakHeapMb: 0,
  }
}

// This many hours in a row, from an hour like 2026-12-01T00.
function hoursFrom(first: string, howMany: number, expected = 1): ReportHour[] {
  const start = Date.parse(`${first}:00:00Z`)
  return Array.from({ length: howMany }, (_, index) => {
    const at = new Date(start + index * 3_600_000).toISOString()
    return hour(`${at.slice(0, 4)}${at.slice(5, 7)}${at.slice(8, 10)}${at.slice(11, 13)}`, expected)
  })
}

function group(changed: Partial<Group>): Group {
  return {
    verdict: 'couldnt',
    reasonKind: 'timeout',
    reason: 'after price.quote',
    runs: 30,
    firstHour: '2026120113',
    lastHour: '2026120115',
    differences: [],
    runIds: ['run-1'],
    ...changed,
  }
}

function rule(changed: Partial<Rule>): Rule {
  return {
    id: 'ignore-priced-at',
    kind: 'ignore',
    status: 'approved',
    pattern: 'state:/lines/*/pricedAt',
    reason: 'The new path writes the time of the replay',
    hits: 5,
    proposedHits: 0,
    ...changed,
  }
}

describe('tabOf', () => {
  it('reads the tab from the address', () => {
    expect(tabOf('overview')).toBe('overview')
    expect(tabOf('not-a-match')).toBe('not-a-match')
    expect(tabOf('hours')).toBe('hours')
  })

  it('opens the Overview for an address with no tab, and for a name that the report does not have', () => {
    expect(tabOf(null)).toBe('overview')
    expect(tabOf('')).toBe('overview')
    expect(tabOf('notamatch')).toBe('overview')
    expect(tabOf('Overview')).toBe('overview')
  })
})

describe('tabForKey', () => {
  it('moves to the next tab and to the one before with the arrow keys', () => {
    expect(tabForKey('overview', 'ArrowRight')).toBe('not-a-match')
    expect(tabForKey('rules', 'ArrowLeft')).toBe('not-a-match')
  })

  it('goes around the two ends', () => {
    expect(tabForKey('hours', 'ArrowRight')).toBe('overview')
    expect(tabForKey('overview', 'ArrowLeft')).toBe('hours')
  })

  it('goes to the first and the last tab with Home and End', () => {
    expect(tabForKey('coverage', 'Home')).toBe('overview')
    expect(tabForKey('coverage', 'End')).toBe('hours')
  })

  it('moves nowhere with any other key', () => {
    expect(tabForKey('overview', 'Enter')).toBeNull()
    expect(tabForKey('overview', 'a')).toBeNull()
    expect(tabForKey('overview', 'ArrowDown')).toBeNull()
  })
})

describe('tabCount', () => {
  it('counts the groups, the rules, the gaps and the hours of the sample report', () => {
    expect(tabCount('overview', sample)).toBeNull()
    expect(tabCount('not-a-match', sample)).toBe('6')
    expect(tabCount('rules', sample)).toBe('3')
    expect(tabCount('coverage', sample)).toBe('2 gaps')
    expect(tabCount('resources', sample)).toBeNull()
    expect(tabCount('hours', sample)).toBe('24')
  })

  it('shows a count of zero too', () => {
    expect(tabCount('not-a-match', withReport({ groups: [] }))).toBe('0')
    expect(tabCount('coverage', withReport({ coverage: { ...sample.coverage, gapCount: 0 } }))).toBe('0 gaps')
  })

  it('says gap for one gap', () => {
    expect(tabCount('coverage', withReport({ coverage: { ...sample.coverage, gapCount: 1 } }))).toBe('1 gap')
  })

  it('has no count of gaps when coverage was not measured', () => {
    const notMeasured = { ...sample.coverage, measured: false, gapCount: 0 }
    expect(tabCount('coverage', withReport({ coverage: notMeasured }))).toBeNull()
  })
})

describe('verdictTiles', () => {
  it('gives the five tiles of the frame "Report, Overview"', () => {
    expect(verdictTiles(sample)).toEqual([
      { key: 'runs', name: 'Recorded runs', value: '120K', line: '120,000 in 24 hours' },
      { key: 'match', name: 'Match', value: '98.53%', line: '118,240 runs' },
      { key: 'expected', name: 'Expected difference', value: '1.09%', line: '1,310 runs · 1 group' },
      { key: 'mismatch', name: 'Mismatch', value: '0.34%', line: '402 runs · 3 groups' },
      { key: 'couldnt', name: "Couldn't replay", value: '0.040%', line: '48 runs · 2 groups' },
    ])
  })

  it('does not repeat a count that is written in full', () => {
    const totals = { runs: 64812, match: 64790, expected: 0, mismatch: 19, couldnt: 3 }
    const tiles = verdictTiles(withReport({ totals, hours: sample.hours.slice(0, 1) }))
    expect(tiles[0]).toEqual({ key: 'runs', name: 'Recorded runs', value: '64,812', line: 'in 1 hour' })
  })

  it('names no groups for a verdict that has none', () => {
    const totals = { runs: 100, match: 99, expected: 0, mismatch: 1, couldnt: 0 }
    const groups = [group({ verdict: 'mismatch', reasonKind: 'difference', reason: 'state /total changed', runs: 1 })]
    const tiles = verdictTiles(withReport({ totals, groups }))
    expect(tiles.map((tile) => tile.line)).toEqual(['in 24 hours', '99 runs', '0 runs', '1 run · 1 group', '0 runs'])
    expect(tiles.map((tile) => tile.value)).toEqual(['100', '99.00%', '0%', '1.00%', '0%'])
  })
})

describe('verdictBar', () => {
  it('gives the pieces of the frame: Match takes the rest, and a small share keeps a width that shows', () => {
    expect(verdictBar(sample.totals)).toEqual([
      { verdict: 'match', width: null, minWidth: 10 },
      { verdict: 'expected', width: '1.09%', minWidth: 10 },
      { verdict: 'mismatch', width: '0.34%', minWidth: 6 },
      { verdict: 'couldnt', width: '0.04%', minWidth: 4 },
    ])
  })

  it('has no piece for a verdict with no run', () => {
    expect(verdictBar({ runs: 100, match: 100, expected: 0, mismatch: 0, couldnt: 0 })).toEqual([
      { verdict: 'match', width: null, minWidth: 10 },
    ])
    expect(verdictBar({ runs: 0, match: 0, expected: 0, mismatch: 0, couldnt: 0 })).toEqual([])
  })

  it('gives every piece a width when no run is a Match', () => {
    expect(verdictBar({ runs: 200, match: 0, expected: 0, mismatch: 150, couldnt: 50 })).toEqual([
      { verdict: 'mismatch', width: '75.00%', minWidth: 10 },
      { verdict: 'couldnt', width: '25.00%', minWidth: 10 },
    ])
  })

  it('never gives a smaller share the wider least width', () => {
    const pieces = verdictBar({ runs: 1_000_000, match: 994_990, expected: 10, mismatch: 5000, couldnt: 0 })
    expect(pieces).toEqual([
      { verdict: 'match', width: null, minWidth: 10 },
      { verdict: 'expected', width: '0.00%', minWidth: 4 },
      { verdict: 'mismatch', width: '0.50%', minWidth: 6 },
    ])
  })

  it('gives a share of exactly 1% the widest least width, and a share of exactly 0.1% the middle one', () => {
    const pieces = verdictBar({ runs: 100_000, match: 98_900, expected: 1000, mismatch: 100, couldnt: 0 })
    expect(pieces.slice(1)).toEqual([
      { verdict: 'expected', width: '1.00%', minWidth: 10 },
      { verdict: 'mismatch', width: '0.10%', minWidth: 6 },
    ])
  })

  it('names all four counts for a screen reader', () => {
    expect(verdictBarLabel(sample.totals)).toBe(
      "Match 118,240, Expected difference 1,310, Mismatch 402, Couldn't replay 48",
    )
  })
})

describe('notAMatchChart', () => {
  it('has one bar for each of the 24 hours of the sample report', () => {
    const chart = notAMatchChart(sample.hours)
    expect(chart.per).toBe('hour')
    expect(chart.bars).toHaveLength(24)
    expect(chart.bars[14]).toEqual({
      key: '2026120114',
      name: '14:00',
      expected: 84,
      mismatch: 99,
      couldnt: 9,
      total: 192,
      failedHours: 0,
    })
    expect(chart.bars.reduce((sum, bar) => sum + bar.total, 0)).toBe(1760)
  })

  it('has the axis of the frame: 200 at the top, in steps of 50', () => {
    expect(notAMatchChart(sample.hours).ticks).toEqual([200, 150, 100, 50, 0])
  })

  it('labels every third hour of a day, as the frame does', () => {
    expect(notAMatchChart(sample.hours).labels).toEqual(
      ['00:00', '03:00', '06:00', '09:00', '12:00', '15:00', '18:00', '21:00'].map((text, index) => ({
        at: index * 3,
        span: 3,
        text,
        day: null,
      })),
    )
  })

  it('picks round steps that are whole runs, and an axis that ends at or above the highest bar', () => {
    const ticksFor = (highest: number) => notAMatchChart([hour('2026120100', highest), hour('2026120101', 1)]).ticks
    expect(ticksFor(1)).toEqual([1, 0])
    expect(ticksFor(3)).toEqual([3, 2, 1, 0])
    expect(ticksFor(4)).toEqual([4, 3, 2, 1, 0])
    expect(ticksFor(5)).toEqual([6, 4, 2, 0])
    expect(ticksFor(10)).toEqual([10, 5, 0])
    expect(ticksFor(100)).toEqual([100, 75, 50, 25, 0])
    expect(ticksFor(110)).toEqual([150, 100, 50, 0])
    expect(ticksFor(192)).toEqual([200, 150, 100, 50, 0])
    expect(ticksFor(200)).toEqual([200, 150, 100, 50, 0])
    expect(ticksFor(201)).toEqual([300, 200, 100, 0])
    expect(ticksFor(1200)).toEqual([1500, 1000, 500, 0])
  })

  it('has no axis when every run is a Match', () => {
    const chart = notAMatchChart(hoursFrom('2026-12-01T00', 24, 0))
    expect(chart.ticks).toEqual([])
    expect(chart.bars.every((bar) => bar.total === 0)).toBe(true)
  })

  it('labels every hour of a short time range', () => {
    const chart = notAMatchChart(hoursFrom('2026-12-01T05', 3))
    expect(chart.labels).toEqual([
      { at: 0, span: 1, text: '05:00', day: null },
      { at: 1, span: 1, text: '06:00', day: null },
      { at: 2, span: 1, text: '07:00', day: null },
    ])
  })

  it('puts the labels at even hours when it labels every second hour', () => {
    const chart = notAMatchChart(hoursFrom('2026-12-01T05', 10))
    expect(chart.labels.map((label) => [label.at, label.span, label.text])).toEqual([
      [1, 2, '06:00'],
      [3, 2, '08:00'],
      [5, 2, '10:00'],
      [7, 2, '12:00'],
      [9, 1, '14:00'],
    ])
  })

  it('names the day of an hour when the time range has more than one day', () => {
    const chart = notAMatchChart(hoursFrom('2026-12-01T00', 48))
    expect(chart.per).toBe('hour')
    expect(chart.bars[0].name).toBe('1 Dec 00:00')
    expect(chart.bars[38].name).toBe('2 Dec 14:00')
    expect(chart.labels).toEqual([
      { at: 0, span: 6, text: '00:00', day: '1 Dec' },
      { at: 6, span: 6, text: '06:00', day: null },
      { at: 12, span: 6, text: '12:00', day: null },
      { at: 18, span: 6, text: '18:00', day: null },
      { at: 24, span: 6, text: '00:00', day: '2 Dec' },
      { at: 30, span: 6, text: '06:00', day: null },
      { at: 36, span: 6, text: '12:00', day: null },
      { at: 42, span: 6, text: '18:00', day: null },
    ])
  })

  it('gives the first label its day when the time range starts in the middle of a day', () => {
    const chart = notAMatchChart(hoursFrom('2026-12-01T20', 30))
    expect(chart.labels.map((label) => [label.at, label.text, label.day])).toEqual([
      [0, '20:00', '1 Dec'],
      [4, '00:00', '2 Dec'],
      [8, '04:00', null],
      [12, '08:00', null],
      [16, '12:00', null],
      [20, '16:00', null],
      [24, '20:00', null],
      [28, '00:00', '3 Dec'],
    ])
  })

  it('keeps one bar for each hour up to 72 hours', () => {
    const chart = notAMatchChart(hoursFrom('2026-12-01T00', 72))
    expect(chart.per).toBe('hour')
    expect(chart.bars).toHaveLength(72)
    expect(chart.labels.map((label) => label.text)).toEqual(['00:00', '12:00', '00:00', '12:00', '00:00', '12:00'])
  })

  it('has one bar for each day of a longer time range', () => {
    const chart = notAMatchChart(hoursFrom('2026-12-01T00', 73, 2))
    expect(chart.per).toBe('day')
    expect(chart.bars.map((bar) => [bar.key, bar.name, bar.expected, bar.total])).toEqual([
      ['20261201', '1 Dec', 48, 48],
      ['20261202', '2 Dec', 48, 48],
      ['20261203', '3 Dec', 48, 48],
      ['20261204', '4 Dec', 2, 2],
    ])
    expect(chart.labels).toEqual([
      { at: 0, span: 1, text: '1 Dec', day: null },
      { at: 1, span: 1, text: '2 Dec', day: null },
      { at: 2, span: 1, text: '3 Dec', day: null },
      { at: 3, span: 1, text: '4 Dec', day: null },
    ])
  })

  it('labels every second day of the longest time range: 14 days', () => {
    const chart = notAMatchChart(hoursFrom('2026-12-01T00', 336))
    expect(chart.bars).toHaveLength(14)
    expect(chart.labels.map((label) => [label.at, label.span, label.text])).toEqual([
      [0, 2, '1 Dec'],
      [2, 2, '3 Dec'],
      [4, 2, '5 Dec'],
      [6, 2, '7 Dec'],
      [8, 2, '9 Dec'],
      [10, 2, '11 Dec'],
      [12, 2, '13 Dec'],
    ])
  })

  it('labels every day up to 8 days, and every second day from 9 days', () => {
    const texts = (days: number) =>
      notAMatchChart(hoursFrom('2026-12-01T00', days * 24)).labels.map((label) => label.text)
    expect(texts(8)).toEqual(['1 Dec', '2 Dec', '3 Dec', '4 Dec', '5 Dec', '6 Dec', '7 Dec', '8 Dec'])
    expect(texts(9)).toEqual(['1 Dec', '3 Dec', '5 Dec', '7 Dec', '9 Dec'])
  })

  it('counts the hours of a bar that are not done', () => {
    const hours = [hour('2026120100', 1), hour('2026120101', 0, 0, 1000, false)]
    expect(notAMatchChart(hours).bars.map((bar) => bar.failedHours)).toEqual([0, 1])
  })

  it('has no bar for a report with no hours', () => {
    expect(notAMatchChart([])).toEqual({ per: 'hour', bars: [], ticks: [], labels: [] })
  })
})

describe('manyDays', () => {
  it('is false for the hours of one day, and true once the last hour is on another day', () => {
    expect(manyDays(sample.hours)).toBe(false)
    expect(manyDays(hoursFrom('2026-12-01T23', 1))).toBe(false)
    expect(manyDays(hoursFrom('2026-12-01T23', 2))).toBe(true)
    expect(manyDays([])).toBe(false)
  })
})

describe('axisValue', () => {
  it('writes a small axis in full', () => {
    expect(axisValue(150, 200)).toBe('150')
    expect(axisValue(1500, 2000)).toBe('1,500')
  })

  it('writes the whole axis in thousands from a top value of 10,000', () => {
    expect(axisValue(10000, 10000)).toBe('10K')
    expect(axisValue(2500, 10000)).toBe('2.5K')
    expect(axisValue(12500, 50000)).toBe('12.5K')
  })

  it('writes the whole axis in millions from a top value of one million', () => {
    expect(axisValue(1_500_000, 2_000_000)).toBe('1.5M')
    expect(axisValue(250_000, 1_000_000)).toBe('0.25M')
  })

  it('writes zero as 0 on every axis', () => {
    expect(axisValue(0, 200)).toBe('0')
    expect(axisValue(0, 50000)).toBe('0')
    expect(axisValue(0, 2_000_000)).toBe('0')
  })
})

describe('what the chart tells without the eye', () => {
  it('names the highest hour, as the frame does', () => {
    expect(chartLabel(notAMatchChart(sample.hours))).toBe(
      'Runs that are not a Match for each of the 24 hours. Highest at 14:00 with 192 runs.',
    )
  })

  it('names the first of two hours that are equally high', () => {
    const chart = notAMatchChart([hour('2026120100', 7), hour('2026120101', 7)])
    expect(chartLabel(chart)).toBe('Runs that are not a Match for each of the 2 hours. Highest at 00:00 with 7 runs.')
  })

  it('names the highest day of a long time range', () => {
    const hours = hoursFrom('2026-12-01T00', 96, 0)
    hours[50] = hour(hours[50].hour, 0, 1024)
    expect(chartLabel(notAMatchChart(hours))).toBe(
      'Runs that are not a Match for each of the 4 days. Highest on 3 Dec with 1,024 runs.',
    )
  })

  it('counts the runs of a time range of one hour', () => {
    expect(chartLabel(notAMatchChart([hour('2026120100', 10, 2)]))).toBe(
      'Runs that are not a Match in the one hour: 12.',
    )
  })

  it('says so when every run is a Match', () => {
    expect(chartLabel(notAMatchChart(hoursFrom('2026-12-01T00', 24, 0)))).toBe('Every recorded run is a Match.')
  })

  it('reads the three counts of a bar under the pointer', () => {
    const chart = notAMatchChart(sample.hours)
    expect(barTip(chart.bars[14])).toBe("14:00 · Mismatch 99 · Couldn't replay 9 · Expected difference 84")
    expect(barTip(chart.bars[0])).toBe("00:00 · Mismatch 0 · Couldn't replay 0 · Expected difference 49")
  })

  it('says that an hour failed', () => {
    const chart = notAMatchChart([hour('2026120100', 1), hour('2026120101', 0, 0, 1000, false)])
    expect(barTip(chart.bars[1])).toBe(
      "01:00 · Mismatch 0 · Couldn't replay 1,000 · Expected difference 0 · 1 hour failed",
    )
  })
})

describe('signOff', () => {
  it('gives the six facts of the frame "Report, Overview"', () => {
    expect(signOff(sample)).toEqual([
      { mark: 'ok', fact: 'All 24 hours finished', detail: '120,000 runs replayed' },
      {
        mark: 'bad',
        fact: '402 runs are a Mismatch',
        detail: '3 groups. Fix the new path, or cover it with an approved rule.',
      },
      { mark: 'warn', fact: '48 runs could not be replayed', detail: '2 groups, 0.040% of all runs' },
      { mark: 'warn', fact: 'Coverage: no verdict', detail: 'The window is 1 full day. At least 3 are needed.' },
      { mark: 'info', fact: '1 approved rule never used', detail: 'Candidate to delete: mask-trace-id' },
      { mark: 'info', fact: '1 rule only proposed', detail: 'expected-rounding would cover 28 runs' },
    ])
  })

  it('has four facts when nothing is wrong, and all of them are good', () => {
    const clean = withReport({
      totals: { runs: 500, match: 500, expected: 0, mismatch: 0, couldnt: 0 },
      groups: [],
      rules: [rule({})],
      hours: sample.hours.slice(0, 1),
      coverage: { ...sample.coverage, verdict: 'covered', why: [], lines: 15, coveredLines: 15, gapCount: 0 },
    })
    expect(signOff(clean)).toEqual([
      { mark: 'ok', fact: 'The hour finished', detail: '500 runs replayed' },
      { mark: 'ok', fact: 'No run is a Mismatch', detail: 'No replayed run has a difference.' },
      { mark: 'ok', fact: 'Every run could be replayed', detail: 'No run was left out of the comparison.' },
      { mark: 'ok', fact: 'Coverage: covered', detail: '15 of 15 lines with code fully run.' },
    ])
  })

  it('says that approved rules cover the differences when no run is a Mismatch', () => {
    const totals = { runs: 500, match: 480, expected: 20, mismatch: 0, couldnt: 0 }
    expect(signOff(withReport({ totals }))[1]).toEqual({
      mark: 'ok',
      fact: 'No run is a Mismatch',
      detail: 'Every difference is covered by an approved rule.',
    })
  })

  it('names the first hour that failed, and why', () => {
    const hours = [hour('2026120100'), hour('2026120101', 0, 0, 1000, false), hour('2026120102', 0, 0, 1000, false)]
    expect(signOff(withReport({ hours }))[0]).toEqual({
      mark: 'bad',
      fact: '2 of 3 hours failed',
      detail: 'First: 1 Dec 2026, 01:00, the worker stopped',
    })
  })

  it('says so when a failed hour has no reason', () => {
    const hours = [{ ...hour('2026120100', 0, 0, 1000, false), failure: null }]
    expect(signOff(withReport({ hours }))[0]).toEqual({
      mark: 'bad',
      fact: '1 of 1 hour failed',
      detail: 'First: 1 Dec 2026, 00:00, no reason recorded',
    })
  })

  it('writes one run and one group without an s', () => {
    const report = withReport({
      totals: { runs: 1000, match: 998, expected: 0, mismatch: 1, couldnt: 1 },
      groups: [group({ verdict: 'mismatch', runs: 1 }), group({ verdict: 'couldnt', runs: 1 })],
    })
    expect(signOff(report).slice(1, 3)).toEqual([
      {
        mark: 'bad',
        fact: '1 run is a Mismatch',
        detail: '1 group. Fix the new path, or cover it with an approved rule.',
      },
      { mark: 'warn', fact: '1 run could not be replayed', detail: '1 group, 0.10% of all runs' },
    ])
  })

  it('marks a coverage that is not covered as bad, and says why', () => {
    const coverage = { ...sample.coverage, verdict: 'not covered', why: ['2 lines were never or only partly run'] }
    expect(signOff(withReport({ coverage }))[3]).toEqual({
      mark: 'bad',
      fact: 'Coverage: not covered',
      detail: '2 lines were never or only partly run.',
    })
  })

  it('gives every reason of a coverage with no verdict', () => {
    const why = ['the window is 2 full days, at least 3 are needed', 'coverage was not measured']
    const coverage = { ...sample.coverage, verdict: 'no verdict', why, measured: false }
    expect(signOff(withReport({ coverage }))[3]).toEqual({
      mark: 'warn',
      fact: 'Coverage: no verdict',
      detail: 'The window is 2 full days. At least 3 are needed. Coverage was not measured.',
    })
  })

  it('says that coverage was not measured when the report gives no reason for its verdict', () => {
    const coverage = { ...sample.coverage, verdict: 'no verdict', why: [], measured: false }
    expect(signOff(withReport({ coverage }))[3].detail).toBe('Coverage was not measured.')
  })

  it('lists every rule that was never used, and every rule that is only proposed', () => {
    const rules = [
      rule({ id: 'ignore-a', hits: 0 }),
      rule({ id: 'ignore-b', hits: 0 }),
      rule({ id: 'ignore-c', hits: 7 }),
      rule({ id: 'expected-x', status: 'proposed', hits: 0, proposedHits: 1 }),
      rule({ id: 'expected-y', status: 'proposed', hits: 0, proposedHits: 1200 }),
      // A proposed rule is listed even when it would cover no run of this replay.
      rule({ id: 'expected-z', status: 'proposed', hits: 0, proposedHits: 0 }),
    ]
    expect(signOff(withReport({ rules })).slice(4)).toEqual([
      { mark: 'info', fact: '2 approved rules never used', detail: 'Candidates to delete: ignore-a, ignore-b' },
      {
        mark: 'info',
        fact: '3 rules only proposed',
        detail: 'expected-x would cover 1 run; expected-y would cover 1,200 runs; expected-z would cover 0 runs',
      },
    ])
  })
})

describe('whySentence', () => {
  it('writes the count of full days as two sentences, as the frame does', () => {
    expect(whySentence('the window is 1 full days, at least 3 are needed')).toBe(
      'The window is 1 full day. At least 3 are needed.',
    )
    expect(whySentence('the window is 0 full days, at least 3 are needed')).toBe(
      'The window is 0 full days. At least 3 are needed.',
    )
  })

  it('starts any other reason with a capital and ends it with a full stop', () => {
    expect(whySentence('only selected runs were replayed, not the full window')).toBe(
      'Only selected runs were replayed, not the full window.',
    )
    expect(whySentence('the error share is 1.50%, at most 1% is allowed')).toBe(
      'The error share is 1.50%, at most 1% is allowed.',
    )
    expect(whySentence('3 hours are not done')).toBe('3 hours are not done.')
    expect(whySentence('Already a sentence.')).toBe('Already a sentence.')
  })

  it('writes one hour and one line without an s', () => {
    expect(whySentence('1 hours are not done')).toBe('1 hour is not done.')
    expect(whySentence('1 lines were never or only partly run')).toBe('1 line was never or only partly run.')
  })

  it('gives nothing for an empty reason', () => {
    expect(whySentence('')).toBe('')
    expect(whySentence('  ')).toBe('')
  })
})

describe('the largest groups', () => {
  it('puts the group with the most runs first, and keeps the order of groups of the same size', () => {
    const groups = [
      group({ reason: 'a', runs: 5 }),
      group({ reason: 'b', runs: 90 }),
      group({ reason: 'c', runs: 5 }),
      group({ reason: 'd', runs: 12 }),
    ]
    expect(bySize(groups).map((one) => one.reason)).toEqual(['b', 'd', 'a', 'c'])
    expect(groups.map((one) => one.reason)).toEqual(['a', 'b', 'c', 'd'])
  })

  it('knows a group by its verdict, the kind of its reason and its reason', () => {
    expect(groupKey(sample.groups[1])).toBe('mismatch difference state /lines/*/status changed')
    expect(new Set(sample.groups.map(groupKey)).size).toBe(6)
  })
})

describe('coverage on the Overview', () => {
  it('counts the lines of all files by what the runs did with them', () => {
    expect(lineCounts(sample.coverage)).toEqual({ covered: 13, partlyRun: 1, neverRun: 1 })
    const twice = { ...sample.coverage, files: [...sample.coverage.files, ...sample.coverage.files] }
    expect(lineCounts(twice)).toEqual({ covered: 26, partlyRun: 2, neverRun: 2 })
    expect(lineCounts({ ...sample.coverage, files: [] })).toEqual({ covered: 0, partlyRun: 0, neverRun: 0 })
  })

  it('writes the line of the frame under the share', () => {
    expect(coverageLine(sample.coverage)).toBe('13 of 15 lines with code fully run · verdict: no verdict')
    expect(coverageLine({ ...sample.coverage, lines: 1, coveredLines: 1, verdict: 'covered' })).toBe(
      '1 of 1 line with code fully run · verdict: covered',
    )
  })
})

describe('timeAndMemory', () => {
  it('gives the six rows of the frame "Report, Overview"', () => {
    expect(timeAndMemory(sample, 17 * 60_000)).toEqual([
      { name: 'Wall time', value: '17.0 min' },
      { name: 'Sync, all workers', value: '23.4 min' },
      { name: 'Replay, all workers', value: '46.6 min' },
      { name: 'Peak memory, all JVMs', value: '4,045 MB' },
      { name: 'Peak heap of a worker', value: '722 MB' },
      { name: 'Peak disk use', value: '1,480 MB' },
    ])
  })

  it('takes the wall time of the report when the App does not know when the replay started and ended', () => {
    const report = withReport({ timings: { ...sample.timings, wallMs: 49_683 } })
    expect(timeAndMemory(report, null)[0]).toEqual({ name: 'Wall time', value: '49.7 s' })
    expect(timeAndMemory(report, 0)[0]).toEqual({ name: 'Wall time', value: '49.7 s' })
    expect(timeAndMemory(report, 75_000)[0]).toEqual({ name: 'Wall time', value: '75.0 s' })
  })

  it('writes words for a time of zero', () => {
    const report = withReport({ timings: { wallMs: 0, syncMs: 0, replayMs: 0 } })
    expect(timeAndMemory(report, null).slice(0, 3)).toEqual([
      { name: 'Wall time', value: 'not recorded' },
      { name: 'Sync, all workers', value: 'nothing pulled' },
      { name: 'Replay, all workers', value: 'none' },
    ])
  })

  it('shows a peak only when the report has samples of its measure', () => {
    const resources = [
      { ...sample.resources[0], points: [] },
      // The unit is the one that the report names.
      {
        key: 'workerHeapMb',
        title: 'Largest heap of a worker',
        unit: 'MiB',
        peak: 521.6,
        gapSeconds: 15,
        points: [{ t: 0, v: 521.6 }],
      },
    ]
    expect(timeAndMemory(withReport({ resources }), 1000).slice(3)).toEqual([
      { name: 'Peak heap of a worker', value: '522 MiB' },
    ])
    expect(timeAndMemory(withReport({ resources: [] }), 1000)).toHaveLength(3)
  })
})

describe('the groups of the tab Not a Match', () => {
  it('counts the groups of each verdict, as the chips of the frame do', () => {
    expect(groupCounts(sample.groups)).toEqual({ all: 6, expected: 1, mismatch: 3, couldnt: 2 })
    expect(groupCounts([])).toEqual({ all: 0, expected: 0, mismatch: 0, couldnt: 0 })
  })

  it('writes the hours of a group from its first to its last', () => {
    expect(groupHours(sample.groups[0], false)).toBe('00:00 → 23:00')
    expect(groupHours(sample.groups[1], false)).toBe('08:00 → 19:00')
  })

  it('writes one hour once', () => {
    expect(groupHours(group({ firstHour: '2026120113', lastHour: '2026120113' }), false)).toBe('13:00')
    expect(groupHours(group({ firstHour: '2026120113', lastHour: '2026120113' }), true)).toBe('1 Dec 13:00')
  })

  it('names the day of each hour in a time range of more than one day', () => {
    expect(groupHours(group({ firstHour: '2026120108', lastHour: '2026120219' }), true)).toBe(
      '1 Dec 08:00 → 2 Dec 19:00',
    )
  })

  it('keeps the groups of the chosen verdict', () => {
    const reasons = (found: Group[]) => found.map((one) => one.reason)
    expect(reasons(filterGroups(sample.groups, 'all', '', false))).toHaveLength(6)
    expect(reasons(filterGroups(sample.groups, 'expected', '', false))).toEqual(['ignore-priced-at'])
    expect(reasons(filterGroups(sample.groups, 'couldnt', '', false))).toEqual([
      'after price.quote',
      'unreadable recorded run',
    ])
  })

  it('searches the reason, its kind, the hours, and the path and the rule of a difference', () => {
    const reasons = (search: string) => filterGroups(sample.groups, 'all', search, false).map((one) => one.reason)
    expect(reasons('unreadable')).toEqual(['unreadable recorded run'])
    expect(reasons('timeout')).toEqual(['after price.quote'])
    expect(reasons('13:00')).toEqual(['call price.quote missing', 'after price.quote'])
    expect(reasons('/lines/0/total')).toEqual(['state /lines/*/total changed'])
    expect(reasons('state /lines/0/status')).toEqual(['state /lines/*/status changed'])
    expect(reasons('ignore-priced-at')).toEqual(['ignore-priced-at'])
  })

  it('finds a group by the rule of one of its differences, when the reason does not name that rule', () => {
    const covered = {
      scope: 'call',
      path: 'price.quote:request/traceId',
      kind: 'changed',
      recorded: 'string(32)',
      replayed: 'string(32)',
      ruleId: 'mask-trace-id',
    }
    const groups = [
      group({ verdict: 'mismatch', reasonKind: 'difference', reason: 'state /total changed', differences: [covered] }),
      group({}),
    ]
    expect(filterGroups(groups, 'all', 'mask-trace', false)).toEqual([groups[0]])
  })

  it('does not mind capitals or spaces around the search', () => {
    const reasons = (search: string) => filterGroups(sample.groups, 'all', search, false).map((one) => one.reason)
    expect(reasons('  PRICE.QUOTE ')).toEqual(['call price.quote missing', 'after price.quote'])
    expect(reasons('   ')).toHaveLength(6)
  })

  it('applies the verdict and the search together', () => {
    const found = filterGroups(sample.groups, 'mismatch', 'price.quote', false)
    expect(found.map((one) => one.reason)).toEqual(['call price.quote missing'])
    expect(filterGroups(sample.groups, 'expected', 'price.quote', false)).toEqual([])
  })

  it('finds a group by its day when the hours name their day', () => {
    const groups = [group({ firstHour: '2026120108', lastHour: '2026120219' })]
    expect(filterGroups(groups, 'all', '2 dec', true)).toHaveLength(1)
    expect(filterGroups(groups, 'all', '2 dec', false)).toHaveLength(0)
  })

  it('counts the groups under the list', () => {
    expect(groupsFooter(6, 6)).toBe('6 groups')
    expect(groupsFooter(2, 6)).toBe('2 of 6 groups')
    expect(groupsFooter(0, 6)).toBe('0 of 6 groups')
    expect(groupsFooter(1, 1)).toBe('1 group')
    expect(groupsFooter(0, 0)).toBe('0 groups')
  })

  it('says how many run ids of a group the report kept', () => {
    expect(runIdsTitle(sample.groups[0])).toBe('Run ids (5 of 1,310)')
    const many = group({ runs: 4200, runIds: Array.from({ length: 1000 }, (_, index) => `run-${index}`) })
    expect(runIdsTitle(many)).toBe('Run ids (1,000 of 4,200)')
  })
})

describe('differenceRow', () => {
  it('shows the differences of the frame "Report, Not a Match"', () => {
    expect(differenceRow(sample.groups[0].differences[0])).toEqual({
      path: 'state /lines/0/pricedAt',
      change: 'changed',
      recorded: 'string(20)',
      replayed: 'string(20)',
      rule: 'ignore-priced-at',
    })
    expect(differenceRow(sample.groups[1].differences[0])).toEqual({
      path: 'state /lines/0/status',
      change: 'changed',
      recorded: '"PRICED"',
      replayed: '"REJECTED"',
      rule: '—',
    })
  })

  it('writes a missing call as "missing", with a dash for the side that has nothing', () => {
    expect(differenceRow(sample.groups[2].differences[0])).toEqual({
      path: 'call price.quote',
      change: 'missing',
      recorded: 'object(3)',
      replayed: '—',
      rule: '—',
    })
  })

  it('writes a call that was not recorded as "unrecorded", and keeps every other kind as it is', () => {
    const call = { scope: 'call', path: 'tax.rate', recorded: null, replayed: 'object(2 keys)', ruleId: null }
    expect(differenceRow({ ...call, kind: 'call unrecorded' })).toEqual({
      path: 'call tax.rate',
      change: 'unrecorded',
      recorded: '—',
      replayed: 'object(2 keys)',
      rule: '—',
    })
    expect(differenceRow({ ...call, kind: 'order changed' }).change).toBe('order changed')
    expect(differenceRow({ ...call, kind: 'changed' }).change).toBe('changed')
    expect(differenceRow({ ...call, scope: 'state', kind: 'added' }).change).toBe('added')
  })
})

describe('whyNoDifferences', () => {
  const settings = sample.settings

  it('needs no sentence for a group that has differences', () => {
    expect(whyNoDifferences(sample.groups[0], settings)).toBeNull()
    expect(whyNoDifferences(sample.groups[1], settings)).toBeNull()
    // Also not when the kind of its reason has a sentence.
    const unrecorded = group({
      verdict: 'mismatch',
      reasonKind: 'unrecorded call',
      reason: 'call tax.rate unrecorded',
      differences: sample.groups[2].differences,
    })
    expect(whyNoDifferences(unrecorded, settings)).toBeNull()
  })

  it('gives the two sentences of the frame "Report, Not a Match"', () => {
    expect(whyNoDifferences(sample.groups[3], settings)).toEqual({
      title: 'Why the first run could not be replayed',
      text: 'No answer after price.quote within the run time limit of 5000 ms.',
    })
    expect(whyNoDifferences(sample.groups[5], settings)).toEqual({
      title: 'Why the first run could not be replayed',
      text: 'The recorded run could not be read, so it was not replayed.',
    })
  })

  it('names no limit when the report does not have the setting', () => {
    expect(whyNoDifferences(sample.groups[3], {})?.text).toBe(
      'No answer after price.quote within the run time limit.',
    )
  })

  it('says so when a run timed out before its first downstream call', () => {
    const timedOut = group({ reason: 'after no downstream call' })
    expect(whyNoDifferences(timedOut, settings)?.text).toBe(
      'No answer within the run time limit of 5000 ms, before any downstream call.',
    )
    // A reason that does not name a call is not put into the sentence.
    expect(whyNoDifferences(group({ reason: 'the run took too long' }), settings)?.text).toBe(
      'No answer within the run time limit of 5000 ms.',
    )
  })

  it('has a sentence for every other kind of reason of a run that could not be replayed', () => {
    const text = (reasonKind: string, reason: string) =>
      whyNoDifferences(group({ reasonKind, reason }), settings)?.text
    expect(text('missing data', 'OUTPUT row missing')).toBe('The recorded run is not complete, so it was not replayed.')
    expect(text('out of scope', 'unknown state id 7')).toBe(
      'The run is out of scope for this task handler, so it was not replayed.',
    )
    expect(text('unit failed', 'no result after price.quote')).toBe(
      'The replay itself failed, so the run was not compared.',
    )
  })

  it('says why a Mismatch has no differences', () => {
    const failed = group({ verdict: 'mismatch', reasonKind: 'new-path error', reason: 'IllegalStateException after x' })
    expect(whyNoDifferences(failed, settings)).toEqual({
      title: 'Why the first run is a Mismatch',
      text: 'The new path failed with an error, so there is no result to compare.',
    })
    const unrecorded = group({ verdict: 'mismatch', reasonKind: 'unrecorded call', reason: 'call tax.rate unrecorded' })
    expect(whyNoDifferences(unrecorded, settings)?.text).toBe(
      'The new path made a call that was not recorded, and then failed.',
    )
  })

  it('gives nothing for a kind of reason that it does not know', () => {
    expect(whyNoDifferences(group({ reasonKind: 'something new' }), settings)).toBeNull()
    expect(whyNoDifferences(group({ verdict: 'mismatch', reasonKind: 'difference' }), settings)).toBeNull()
    expect(whyNoDifferences(group({ verdict: 'expected', reasonKind: 'approved rules' }), settings)).toBeNull()
  })
})

describe('ruleHits', () => {
  const rule = (changed: Partial<Rule>): Rule => ({ ...sample.rules[0], ...changed })

  it('gives the column "Runs hit" of the frame "Report, Rules"', () => {
    expect(sample.rules.map(ruleHits)).toEqual([
      { tone: 'count', text: '1,310' },
      { tone: 'unused', text: 'never used' },
      { tone: 'wouldCover', text: 'would cover 28' },
    ])
  })

  it('says that an approved rule was never used, whatever it would cover', () => {
    expect(ruleHits(rule({ status: 'approved', hits: 0, proposedHits: 12 }))).toEqual({ tone: 'unused', text: 'never used' })
  })

  it('counts one run as a use of an approved rule', () => {
    expect(ruleHits(rule({ status: 'approved', hits: 1 }))).toEqual({ tone: 'count', text: '1' })
  })

  it('counts for a rule that is not approved the runs that it would cover, not the runs that it hit', () => {
    expect(ruleHits(rule({ status: 'proposed', hits: 5, proposedHits: 1200 }))).toEqual({
      tone: 'wouldCover',
      text: 'would cover 1,200',
    })
    expect(ruleHits(rule({ status: 'proposed', hits: 0, proposedHits: 0 })).text).toBe('would cover 0')
  })

  it('takes a status that it does not know as not approved', () => {
    expect(ruleHits(rule({ status: 'draft', hits: 9, proposedHits: 3 }))).toEqual({ tone: 'wouldCover', text: 'would cover 3' })
  })
})

describe('the rows of the tab Hours', () => {
  it('gives the first row of the frame "Report, Hours"', () => {
    expect(hourRow(sample.hours[0])).toEqual({
      key: '2026120100',
      name: '1 Dec 00:00',
      done: true,
      failure: null,
      runs: '4,493',
      notAMatch: '49',
      sync: '56.9 s',
      replay: '1.8 min',
      raw: '249.4 MB',
      pack: '52.9 MB',
      peakHeap: '677 MB',
    })
  })

  it('gives the last row of the frame: all hours together, with the highest peak', () => {
    expect(hoursTotal(sample.hours)).toEqual({
      name: '24 hours',
      state: 'all done',
      runs: '120,000',
      notAMatch: '1,760',
      sync: '23.4 min',
      replay: '46.6 min',
      raw: '6,660.7 MB',
      pack: '1,413.0 MB',
      peakHeap: '733 MB',
    })
  })

  it('counts as not a Match every run with another verdict', () => {
    expect(hourRow(hour('2026120100', 30, 12, 5)).notAMatch).toBe('47')
  })

  it('says why an hour is not done, and says so when the report has no reason', () => {
    expect(hourRow(hour('2026120100', 0, 0, 0, false)).failure).toBe('the worker stopped')
    expect(hourRow({ ...hour('2026120100', 0, 0, 0, false), failure: null }).failure).toBe('no reason recorded')
    expect(hourRow({ ...hour('2026120100'), failure: 'left from an earlier try' }).failure).toBeNull()
  })

  it('writes a dash for a time, a size or a heap that the report does not have', () => {
    const empty = hourRow({ ...hour('2026120100'), syncMs: 0, replayMs: 0, rawBytes: 0, packBytes: 0, peakHeapMb: 0 })
    expect([empty.sync, empty.replay, empty.raw, empty.pack, empty.peakHeap]).toEqual(['—', '—', '—', '—', '—'])
    expect(empty.runs).toBe('1,000')
    expect(empty.notAMatch).toBe('0')
  })

  it('counts the hours that failed in the last row, and still adds up what they have', () => {
    const hours = [hour('2026120100', 1), hour('2026120101', 2, 0, 0, false), hour('2026120102', 0, 3, 0, false)]
    const total = hoursTotal(hours)
    expect(total.name).toBe('3 hours')
    expect(total.state).toBe('2 failed')
    expect(total.runs).toBe('3,000')
    expect(total.notAMatch).toBe('6')
    expect(total.replay).toBe('3.0 min')
    expect([total.sync, total.raw, total.pack, total.peakHeap]).toEqual(['—', '—', '—', '—'])
  })

  it('counts an hour as failed by its state, not by a reason that it may still hold', () => {
    const doneWithOldReason = { ...hour('2026120100'), failure: 'left from an earlier try' }
    const failedWithNoReason = { ...hour('2026120101', 0, 0, 0, false), failure: null }
    expect(hoursTotal([doneWithOldReason, failedWithNoReason]).state).toBe('1 failed')
    expect(hoursTotal([doneWithOldReason]).state).toBe('all done')
  })

  it('names one hour as one hour', () => {
    expect(hoursTotal([hour('2026120100')]).name).toBe('1 hour')
  })
})

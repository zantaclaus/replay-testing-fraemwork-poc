import { describe, expect, it } from 'vitest'
import type { Series } from './api.ts'
import { lastSampleTime, plot, resourceChart, sampledFor, timeLabels } from './resources.ts'
import { sampleDoneId, sampleReport } from './test/sample.ts'

// The four series of the frame "Report, Resources": MB over 17 minutes.
const sample = sampleReport(sampleDoneId).resources
const seventeenMinutes = 17 * 60

// A series with these samples, each one a time in seconds and a value. All of it is made up.
function series(samples: [number, number][], changed: Partial<Series> = {}): Series {
  return {
    key: 'diskMb',
    title: 'Disk under the data root',
    unit: 'MB',
    peak: Math.max(0, ...samples.map(([, value]) => value)),
    gapSeconds: 30,
    points: samples.map(([t, v]) => ({ t, v })),
    ...changed,
  }
}

// The line of a chart as the frame draws it: the samples at even steps across the picture, under a top value.
function frameLine(values: number[], top: number): string {
  return values
    .map((value, index) => {
      const x = ((index / (values.length - 1)) * 600).toFixed(1)
      return `${index === 0 ? 'M' : 'L'}${x} ${(150 - (value / top) * 150).toFixed(1)}`
    })
    .join(' ')
}

function chartOf(one: Series, lastTime = seventeenMinutes) {
  const chart = resourceChart(one, lastTime)
  if (chart === null) throw new Error('the series has no sample')
  return chart
}

describe('lastSampleTime', () => {
  it('is 17 minutes for the charts of the frame', () => {
    expect(lastSampleTime(sample)).toBe(seventeenMinutes)
  })

  it('is the last sample of any series, so that all charts share one scale of time', () => {
    expect(lastSampleTime([series([[0, 1], [40, 2]]), series([[0, 1], [95, 2]]), series([])])).toBe(95)
  })

  it('is one second at least, so that a chart always has a width in time', () => {
    expect(lastSampleTime([])).toBe(1)
    expect(lastSampleTime([series([[0, 5]])])).toBe(1)
  })
})

describe('timeLabels', () => {
  it('gives the four times of the frame under a chart of 17 minutes', () => {
    expect(timeLabels(seventeenMinutes)).toEqual([
      { text: '0:00', left: '0.0%', at: 'start' },
      { text: '5:00', left: '29.4%', at: 'middle' },
      { text: '10:00', left: '58.8%', at: 'middle' },
      { text: '15:00', left: '88.2%', at: 'middle' },
    ])
  })

  it('takes a round step for a short and for a long time', () => {
    expect(timeLabels(45).map((label) => label.text)).toEqual(['0:00', '0:15', '0:30', '0:45'])
    expect(timeLabels(9000).map((label) => label.text)).toEqual(['0:00', '1:00:00', '2:00:00'])
    expect(timeLabels(1).map((label) => label.text)).toEqual(['0:00', '0:01'])
  })

  it('gives five times when the samples end on the fourth step, the last one at the right edge', () => {
    expect(timeLabels(1200).map((label) => label.text)).toEqual(['0:00', '5:00', '10:00', '15:00', '20:00'])
    expect(timeLabels(1200).at(-1)).toEqual({ text: '20:00', left: '100.0%', at: 'end' })
  })

  it('lets a time in the last 4% of the chart end at its place, so that it stays inside the card', () => {
    // 20:00 of 20:50 is at 96%, and 20:00 of 20:51 is just under it.
    expect(timeLabels(1250).at(-1)).toEqual({ text: '20:00', left: '96.0%', at: 'end' })
    expect(timeLabels(1251).at(-1)).toEqual({ text: '20:00', left: '95.9%', at: 'middle' })
    // The start is at the left edge, also when it is the only time before the end.
    expect(timeLabels(1).map((label) => label.at)).toEqual(['start', 'end'])
  })

  it('never gives more than five times, and always the start', () => {
    for (const lastTime of [1, 2, 3, 7, 59, 61, 600, 601, 3599, 86_400, 172_800, 172_801, 400_000, 2_000_000]) {
      const labels = timeLabels(lastTime)
      expect(labels[0]).toEqual({ text: '0:00', left: '0.0%', at: 'start' })
      expect(labels.length).toBeGreaterThanOrEqual(2)
      expect(labels.length).toBeLessThanOrEqual(5)
    }
  })
})

describe('sampledFor', () => {
  it('says 17 minutes for the charts of the frame', () => {
    expect(sampledFor(seventeenMinutes)).toBe('17 minutes')
  })

  it('counts a short time in seconds and a long time in hours', () => {
    expect(sampledFor(45)).toBe('45 seconds')
    expect(sampledFor(1)).toBe('1 second')
    expect(sampledFor(89)).toBe('89 seconds')
    expect(sampledFor(90)).toBe('2 minutes')
    expect(sampledFor(5399)).toBe('90 minutes')
    expect(sampledFor(5400)).toBe('1.5 hours')
    expect(sampledFor(9000)).toBe('2.5 hours')
  })
})

describe('resourceChart', () => {
  it('gives the peak, the last value and the number of points of each chart of the frame', () => {
    expect(sample.map((one) => chartOf(one)).map((chart) => [chart.peak, chart.last, chart.points])).toEqual([
      ['4,045 MB', '3,814 MB', '103 points'],
      ['198 MB', '174 MB', '103 points'],
      ['722 MB', '633 MB', '205 points'],
      ['1,480 MB', '1,480 MB', '103 points'],
    ])
  })

  it('names each chart for a screen reader, with its peak and its last value', () => {
    expect(sample.map((one) => chartOf(one).label)).toEqual([
      'Process memory of all JVMs, peak 4,045 MB, last 3,814 MB',
      'Heap of the scheduler, peak 198 MB, last 174 MB',
      'Largest heap of a worker, peak 722 MB, last 633 MB',
      'Disk under the data root, peak 1,480 MB, last 1,480 MB',
    ])
  })

  it('writes the values of the frame at the left of each chart, with a round value at the top', () => {
    expect(sample.map((one) => chartOf(one).ticks.map((tick) => tick.label))).toEqual([
      ['0', '2,000', '4,000', '6,000'],
      ['0', '50', '100', '150', '200'],
      ['0', '200', '400', '600', '800'],
      ['0', '500', '1,000', '1,500'],
    ])
  })

  it('puts each value at its height, and knows the line of zero as the base', () => {
    expect(chartOf(sample[0]).ticks).toEqual([
      { label: '0', top: '100.00', base: true },
      { label: '2,000', top: '66.67', base: false },
      { label: '4,000', top: '33.33', base: false },
      { label: '6,000', top: '0.00', base: false },
    ])
  })

  it('draws the line of the frame through the samples of each chart', () => {
    const tops = [6000, 200, 800, 1500]
    sample.forEach((one, index) => {
      const values = one.points.map((point) => point.v)
      expect(chartOf(one).line).toBe(frameLine(values, tops[index]))
    })
  })

  it('puts the dot on the peak of each chart, where the frame has it', () => {
    expect(sample.map((one) => chartOf(one).peakAt)).toEqual([
      { left: '26.47', top: '32.58' },
      { left: '91.18', top: '1.00' },
      { left: '20.10', top: '9.75' },
      { left: '100.00', top: '1.33' },
    ])
  })

  it('finds no missing sample in the charts of the frame', () => {
    for (const one of sample) {
      const chart = chartOf(one)
      expect(chart.line.match(/M/g)).toHaveLength(1)
      expect(chart.alone).toBe('')
    }
  })

  it('is nothing for a series with no sample', () => {
    expect(resourceChart(series([]), seventeenMinutes)).toBeNull()
  })

  it('breaks the line where samples are missing for longer than the report allows', () => {
    const chart = chartOf(series([[0, 50], [10, 60], [20, 70], [60, 80], [70, 100]]), 100)
    expect(chart.line).toBe('M0.0 75.0 L60.0 60.0 L120.0 45.0 M360.0 30.0 L420.0 0.0')
    expect(chart.alone).toBe('')
  })

  it('keeps the line whole over a pause that is as long as the report allows', () => {
    const chart = chartOf(series([[0, 50], [30, 100]]), 100)
    expect(chart.line).toBe('M0.0 75.0 L180.0 0.0')
  })

  it('draws a sample with no neighbour as a dot of its own', () => {
    const chart = chartOf(series([[0, 50], [10, 60], [50, 100], [90, 70], [100, 80]]), 100)
    expect(chart.line).toBe('M0.0 75.0 L60.0 60.0 M300.0 0.0 M540.0 45.0 L600.0 30.0')
    expect(chart.alone).toBe('M300.0 0.0l0 0')
  })

  it('draws the only sample of a series as a dot', () => {
    // 80 is a round value itself, so it is the top of the chart.
    const chart = chartOf(series([[0, 80]]), 1)
    expect(chart.line).toBe('M0.0 0.0')
    expect(chart.alone).toBe('M0.0 0.0l0 0')
    expect(chart.points).toBe('1 point')
  })

  it('never breaks the line when the report names no pause as too long', () => {
    const chart = chartOf(series([[0, 50], [500, 100]], { gapSeconds: 0 }), 1000)
    expect(chart.line).toBe('M0.0 75.0 L300.0 0.0')
    expect(chart.alone).toBe('')
  })

  it('takes the first of the highest samples as the peak', () => {
    const chart = chartOf(series([[0, 10], [10, 90], [20, 40], [30, 90], [40, 20]]), 40)
    expect(chart.peak).toBe('90 MB')
    expect(chart.peakAt).toEqual({ left: '25.00', top: '10.00' })
    expect(chart.last).toBe('20 MB')
  })

  it('draws on the scale of time of all charts, so a series that ends early stops early', () => {
    const chart = chartOf(series([[0, 100], [510, 100]], { gapSeconds: 600 }), seventeenMinutes)
    expect(chart.line).toBe(`M0.0 0.0 L${plot.width / 2}.0 0.0`)
  })

  it('writes a value as a whole number with the unit of the report', () => {
    const chart = chartOf(series([[0, 521.6], [10, 87.4]], { unit: 'MiB' }), 10)
    expect([chart.peak, chart.last]).toEqual(['522 MiB', '87 MiB'])
    expect(chart.label).toBe('Disk under the data root, peak 522 MiB, last 87 MiB')
  })

  it('gives a chart of values under one, or of zero only, one step up to 1', () => {
    expect(chartOf(series([[0, 0.2], [10, 0.4]]), 10).ticks.map((tick) => tick.label)).toEqual(['0', '1'])
    const flat = chartOf(series([[0, 0], [10, 0]]), 10)
    expect(flat.ticks.map((tick) => tick.label)).toEqual(['0', '1'])
    expect(flat.line).toBe('M0.0 150.0 L600.0 150.0')
  })

  it('has four steps or fewer up to the top, for any peak', () => {
    for (const peak of [1, 3, 7, 9.5, 11, 99, 101, 250, 251, 999, 1001, 4045, 12_345, 987_654]) {
      const ticks = chartOf(series([[0, peak]]), 1).ticks
      expect(ticks.length).toBeGreaterThanOrEqual(2)
      expect(ticks.length).toBeLessThanOrEqual(5)
      // The last line is the top of the chart, and the peak is not above it.
      expect(ticks.at(-1)?.top).toBe('0.00')
      expect(Number(chartOf(series([[0, peak]]), 1).peakAt.top)).toBeGreaterThanOrEqual(0)
    }
  })

  it('writes the values of a chart of 10,000 or more in short, so that they fit at the left of the chart', () => {
    const labels = (peak: number) => chartOf(series([[0, peak]]), 1).ticks.map((tick) => tick.label)
    expect(labels(4045)).toEqual(['0', '2,000', '4,000', '6,000'])
    // The whole chart is written in the unit of its top value.
    expect(labels(9999)).toEqual(['0', '2.5K', '5K', '7.5K', '10K'])
    expect(labels(7000)).toEqual(['0', '2,000', '4,000', '6,000', '8,000'])
    expect(labels(12_345)).toEqual(['0', '5K', '10K', '15K'])
    expect(labels(1_234_567)).toEqual(['0', '0.5M', '1M', '1.5M'])
  })
})

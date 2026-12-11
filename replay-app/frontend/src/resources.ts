import type { Series } from './api.ts'
import { chartTime, count } from './format.ts'
import { axisValue, countStep } from './report.ts'

// The rules of the tab Resources: how a series of samples becomes a chart. They are plain functions,
// so that they can be tested without a page.

// The drawing area of a chart, in the units of its picture. The page stretches the picture to the room it has.
export const plot = { width: 600, height: 150 } as const

// A line across the chart with its value. The line of zero is the base of the chart.
export type ValueTick = {
  // The value, in short for a chart of 10,000 or more: 100K, 1.5M. So it fits in the room at the left.
  label: string
  // How far down the chart the line is, in percent of its height.
  top: string
  base: boolean
}

// A time under the chart. The first one starts at its place, which is the left edge. A time in the last 4% of
// the chart ends at its place, so that it stays inside the card. The others are centred on their place.
export type TimeLabel = {
  text: string
  left: string
  at: 'start' | 'middle' | 'end'
}

export type ResourceChartView = {
  peak: string
  last: string
  points: string
  // What a screen reader reads in place of the picture.
  label: string
  ticks: ValueTick[]
  // The line through the samples. It breaks where samples are missing.
  line: string
  // The samples that have no neighbour to draw a line to. Each one is drawn as a dot.
  alone: string
  // Where the peak is, in percent of the width and of the height of the chart.
  peakAt: { left: string; top: string }
}

// The time that the charts of one report share, in seconds: the last sample of any series, and one second at least.
// With one scale of time, the charts can be read side by side.
export function lastSampleTime(series: Series[]): number {
  return Math.max(1, ...series.flatMap((one) => one.points.map((point) => point.t)))
}

// The steps between two times under a chart, in seconds.
const timeSteps = [1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 900, 1800, 3600, 7200, 10800, 21600, 43200]

const day = 86400

// The times under a chart: at most five, at a round step. Samples of more than two days get a step of whole days.
export function timeLabels(lastTime: number): TimeLabel[] {
  const step = timeSteps.find((candidate) => lastTime / candidate <= 4) ?? Math.ceil(lastTime / 4 / day) * day
  const labels: TimeLabel[] = []
  for (let time = 0; time <= lastTime; time += step) {
    const part = time / lastTime
    labels.push({
      text: chartTime(time),
      left: `${(part * 100).toFixed(1)}%`,
      at: time === 0 ? 'start' : part >= 0.96 ? 'end' : 'middle',
    })
  }
  return labels
}

// How long the samples of a report go on, in words, like 45 seconds, 17 minutes or 2.5 hours.
export function sampledFor(lastTime: number): string {
  if (lastTime < 90) {
    const seconds = Math.round(lastTime)
    return `${seconds} ${seconds === 1 ? 'second' : 'seconds'}`
  }
  if (lastTime < 90 * 60) return `${Math.round(lastTime / 60)} minutes`
  return `${(lastTime / 3600).toFixed(1)} hours`
}

// A value of a series with its unit, like 4,045 MB.
function amount(value: number, unit: string): string {
  return `${count(Math.round(value))} ${unit}`
}

// The chart of one series, or nothing when the series has no sample.
export function resourceChart(series: Series, lastTime: number): ResourceChartView | null {
  const { points } = series
  if (points.length === 0) return null
  // The first of the highest samples.
  const peak = points.reduce((highest, point) => (point.v > highest.v ? point : highest), points[0])
  const last = points[points.length - 1]

  // The top of the chart is a round value at or above the peak, with four steps or fewer up to it.
  const step = countStep(peak.v / 4)
  const top = Math.max(step, Math.ceil(peak.v / step) * step)
  const ticks: ValueTick[] = []
  for (let value = 0; value <= top; value += step) {
    ticks.push({ label: axisValue(value, top), top: ((1 - value / top) * 100).toFixed(2), base: value === 0 })
  }

  const x = (time: number) => ((time / lastTime) * plot.width).toFixed(1)
  const y = (value: number) => (plot.height - (value / top) * plot.height).toFixed(1)
  // More than `gapSeconds` between two samples means that samples are missing: the line does not cross the hole.
  const afterGap = (index: number) =>
    index === 0 || (series.gapSeconds > 0 && points[index].t - points[index - 1].t > series.gapSeconds)
  const line: string[] = []
  const alone: string[] = []
  points.forEach((point, index) => {
    const starts = afterGap(index)
    line.push(`${starts ? 'M' : 'L'}${x(point.t)} ${y(point.v)}`)
    if (starts && (index === points.length - 1 || afterGap(index + 1))) alone.push(`M${x(point.t)} ${y(point.v)}l0 0`)
  })

  return {
    peak: amount(peak.v, series.unit),
    last: amount(last.v, series.unit),
    points: `${count(points.length)} ${points.length === 1 ? 'point' : 'points'}`,
    label: `${series.title}, peak ${amount(peak.v, series.unit)}, last ${amount(last.v, series.unit)}`,
    ticks,
    line: line.join(' '),
    alone: alone.join(' '),
    peakAt: { left: ((peak.t / lastTime) * 100).toFixed(2), top: ((1 - peak.v / top) * 100).toFixed(2) },
  }
}

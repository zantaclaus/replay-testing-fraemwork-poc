import { render, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import type { Report, Series } from '../api.ts'
import { sampleDoneId, sampleReport } from '../test/sample.ts'
import ReportResources from './ReportResources.tsx'

// The report of the frames "Report". Its four series are the charts of the frame "Report, Resources".
const sample = sampleReport(sampleDoneId)

function withReport(changed: Partial<Report>): Report {
  return { ...sample, ...changed }
}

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

function charts(): HTMLElement[] {
  return Array.from(document.querySelectorAll<HTMLElement>('[data-component="ResourceChart"]'))
}

// The two parts of a chart that are for the eye only: the values at its left, and the times under it.
function axes(chart: HTMLElement): { values: HTMLElement[]; times: HTMLElement[] } {
  const [values, times] = Array.from(chart.querySelectorAll<HTMLElement>('div[aria-hidden="true"]'))
  return {
    values: Array.from(values.querySelectorAll('span')),
    times: Array.from(times.querySelectorAll('span')),
  }
}

function texts(elements: Element[]): (string | null)[] {
  return elements.map((element) => element.textContent)
}

describe('The tab Resources', () => {
  it('shows the four charts of the frame, each with its title, peak, last value and number of points', () => {
    render(<ReportResources report={sample} />)

    expect(charts().map((chart) => texts(Array.from(chart.querySelectorAll('h2, h2 + div > span'))))).toEqual([
      ['Process memory of all JVMs', 'Peak 4,045 MB', 'Last 3,814 MB', '103 points'],
      ['Heap of the scheduler', 'Peak 198 MB', 'Last 174 MB', '103 points'],
      ['Largest heap of a worker', 'Peak 722 MB', 'Last 633 MB', '205 points'],
      ['Disk under the data root', 'Peak 1,480 MB', 'Last 1,480 MB', '103 points'],
    ])
  })

  it('says above the charts what they show and for how long the replay was measured', () => {
    render(<ReportResources report={sample} />)

    expect(
      screen.getByText('MB over the 17 minutes of replaying, to compare a later change on cost as well as speed.'),
    ).toBeTruthy()
  })

  it('gives each chart to a screen reader as one picture, named with its peak and its last value', () => {
    render(<ReportResources report={sample} />)

    expect(screen.getAllByRole('img').map((picture) => picture.getAttribute('aria-label'))).toEqual([
      'Process memory of all JVMs, peak 4,045 MB, last 3,814 MB',
      'Heap of the scheduler, peak 198 MB, last 174 MB',
      'Largest heap of a worker, peak 722 MB, last 633 MB',
      'Disk under the data root, peak 1,480 MB, last 1,480 MB',
    ])
    // The values and the times next to a picture are for the eye. Its name says the same.
    for (const chart of charts()) expect(chart.querySelectorAll('div[aria-hidden="true"]')).toHaveLength(2)
  })

  it('writes the values of the frame at the left of each chart, each at the height of its line', () => {
    render(<ReportResources report={sample} />)

    expect(charts().map((chart) => texts(axes(chart).values))).toEqual([
      ['0', '2,000', '4,000', '6,000'],
      ['0', '50', '100', '150', '200'],
      ['0', '200', '400', '600', '800'],
      ['0', '500', '1,000', '1,500'],
    ])
    expect(axes(charts()[0]).values.map((value) => value.style.top)).toEqual(['100%', '66.67%', '33.33%', '0%'])
  })

  it('writes the four times of the frame under each chart, each at its place', () => {
    render(<ReportResources report={sample} />)

    for (const chart of charts()) {
      const { times } = axes(chart)
      expect(texts(times)).toEqual(['0:00', '5:00', '10:00', '15:00'])
      expect(times.map((time) => time.style.left)).toEqual(['0%', '29.4%', '58.8%', '88.2%'])
    }
  })

  it('gives the first time, the times in the middle and a time at the right edge each their own look', () => {
    // Samples for 20 minutes: the last time, 20:00, is at the right edge of the chart.
    render(<ReportResources report={withReport({ resources: [series([[0, 10], [600, 30], [1200, 20]], { gapSeconds: 900 })] })} />)

    const { times } = axes(charts()[0])
    expect(texts(times)).toEqual(['0:00', '5:00', '10:00', '15:00', '20:00'])
    const looks = times.map((time) => time.className)
    expect(looks.every((look) => look !== '')).toBe(true)
    // The first starts at its place, the last ends at its place, the three between them are centred on theirs.
    expect(new Set(looks).size).toBe(3)
    expect(new Set(looks.slice(1, 4)).size).toBe(1)
  })

  it('centres every time of the frame but the first, as the frame does', () => {
    render(<ReportResources report={sample} />)

    const looks = axes(charts()[0]).times.map((time) => time.className)
    expect(new Set(looks).size).toBe(2)
    expect(new Set(looks.slice(1)).size).toBe(1)
  })

  it('writes big values in short at the left of a chart', () => {
    render(<ReportResources report={withReport({ resources: [series([[0, 100_000], [60, 262_144]])] })} />)

    expect(texts(axes(charts()[0]).values)).toEqual(['0', '100K', '200K', '300K'])
    expect(texts(Array.from(charts()[0].querySelectorAll('h2 + div > span')))).toEqual(['Peak 262,144 MB', 'Last 262,144 MB', '2 points'])
  })

  it('draws one line through the samples of a chart, and a dot on its peak', () => {
    render(<ReportResources report={sample} />)

    const [processMemory, , , disk] = charts()
    const paths = processMemory.querySelectorAll('svg path')
    expect(paths).toHaveLength(1)
    // The memory starts at zero, at the lower left corner of the picture.
    expect(paths[0].getAttribute('d')).toMatch(/^M0\.0 150\.0 L5\.9 /)
    expect(paths[0].getAttribute('d')?.split(' L')).toHaveLength(103)
    // The disk fills evenly: from 20 MB at the left to 1,480 MB at the right, under a top of 1,500 MB.
    expect(disk.querySelector('svg path')?.getAttribute('d')).toMatch(/^M0\.0 148\.0 L5\.9 146\.6 .* L600\.0 2\.0$/)

    const dot = within(processMemory).getByRole('img').querySelector<HTMLElement>(':scope > span:last-child')
    expect([dot?.style.left, dot?.style.top]).toEqual(['26.47%', '32.58%'])
  })

  it('lists the settings of the replay in the order of their names', () => {
    render(<ReportResources report={sample} />)

    const settings = document.querySelectorAll('[data-component="SettingsList"]')
    expect(settings).toHaveLength(1)
    expect(within(settings[0] as HTMLElement).getByRole('heading', { name: 'Settings of this replay' })).toBeTruthy()
    expect(texts(Array.from(settings[0].querySelectorAll('dt, dd')))).toEqual([
      'jvm.heapMb',
      '1024',
      'runTimeLimitMs',
      '5000',
      'source.kind',
      'synthetic',
      'store.retain',
      'window',
      'sync.batchSize',
      '5000',
      'warehouse.maxConcurrentQueries',
      '4',
      'workers',
      '4',
    ])
  })

  it('sorts the settings by name, whatever the order of the report', () => {
    const settings = { workers: '8', 'jvm.heapMb': '2048', 'source.kind': 'warehouse' }
    render(<ReportResources report={withReport({ settings })} />)

    expect(texts(Array.from(document.querySelectorAll('dt, dd')))).toEqual([
      'jvm.heapMb',
      '2048',
      'source.kind',
      'warehouse',
      'workers',
      '8',
    ])
  })

  it('pairs each setting with its value for a screen reader', () => {
    render(<ReportResources report={sample} />)

    expect(screen.getAllByRole('term')).toHaveLength(7)
    expect(screen.getAllByRole('definition')).toHaveLength(7)
  })

  it('says so in a chart when the report has no sample of its measure, and still draws the others', () => {
    const resources = [sample.resources[0], { ...sample.resources[1], points: [] }]
    render(<ReportResources report={withReport({ resources })} />)

    const [drawn, empty] = charts()
    expect(within(drawn).getAllByRole('img')).toHaveLength(1)
    expect(within(empty).getByRole('heading', { name: 'Heap of the scheduler' })).toBeTruthy()
    expect(within(empty).getByText('The report has no sample of this measure.')).toBeTruthy()
    expect(within(empty).queryByRole('img')).toBeNull()
    expect(empty.textContent).not.toMatch(/Peak|Last|points/)
  })

  it('says so above the charts when the report has no sample at all', () => {
    const resources = sample.resources.map((one) => ({ ...one, points: [] }))
    render(<ReportResources report={withReport({ resources })} />)

    expect(screen.getByText('The report has no samples of memory or disk.')).toBeTruthy()
    expect(charts()).toHaveLength(4)
    expect(screen.queryByRole('img')).toBeNull()
  })

  it('shows no chart for a report that names no measure, and still shows the settings', () => {
    render(<ReportResources report={withReport({ resources: [] })} />)

    expect(charts()).toHaveLength(0)
    expect(screen.getByText('The report has no samples of memory or disk.')).toBeTruthy()
    expect(screen.getByRole('heading', { name: 'Settings of this replay' })).toBeTruthy()
  })

  it('counts a short time in seconds, and names the unit of the report', () => {
    const resources = [series([[0, 10], [15, 30], [45, 20]], { unit: 'MiB' })]
    render(<ReportResources report={withReport({ resources })} />)

    expect(
      screen.getByText('MiB over the 45 seconds of replaying, to compare a later change on cost as well as speed.'),
    ).toBeTruthy()
    expect(texts(axes(charts()[0]).times)).toEqual(['0:00', '0:15', '0:30', '0:45'])
    expect(texts(Array.from(charts()[0].querySelectorAll('h2 + div > span')))).toEqual(['Peak 30 MiB', 'Last 20 MiB', '3 points'])
  })

  it('draws all charts on the scale of time of the longest series', () => {
    const resources = [
      series([[0, 10], [20, 20]], { key: 'processMb', title: 'Process memory of all JVMs' }),
      series([[0, 10], [20, 20], [40, 30]]),
    ]
    render(<ReportResources report={withReport({ resources })} />)

    const lines = charts().map((chart) => chart.querySelector('svg path')?.getAttribute('d'))
    expect(lines[0]).toMatch(/ L300\.0 0\.0$/)
    expect(lines[1]).toMatch(/ L600\.0 0\.0$/)
    for (const chart of charts()) expect(texts(axes(chart).times)).toEqual(['0:00', '0:10', '0:20', '0:30', '0:40'])
  })

  it('breaks the line where samples are missing, and draws a sample with no neighbour as a dot', () => {
    const resources = [series([[0, 50], [10, 60], [50, 100], [90, 70], [100, 80]])]
    render(<ReportResources report={withReport({ resources })} />)

    const paths = Array.from(charts()[0].querySelectorAll('svg path')).map((path) => path.getAttribute('d'))
    expect(paths).toEqual(['M0.0 75.0 L60.0 60.0 M300.0 0.0 M540.0 45.0 L600.0 30.0', 'M300.0 0.0l0 0'])
  })

  it('says that the report names no setting', () => {
    render(<ReportResources report={withReport({ settings: {} })} />)

    expect(screen.getByText('The report names no setting.')).toBeTruthy()
    expect(screen.queryByRole('term')).toBeNull()
  })
})

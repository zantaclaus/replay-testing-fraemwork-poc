import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { Link, Route, Routes, useLocation, useNavigate } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { Group, Replay, ReplayStatus, Report } from '../api.ts'
import ReplayPage from '../pages/ReplayPage.tsx'
import { renderInApp, stubApi } from '../test/render.tsx'
import { sampleDoneId, sampleReport, sampleStateIds, sampleStatus } from '../test/sample.ts'

// The report belongs to the page of its replay: the open tab is in the address of that page.
// So these specs open the page of a replay that is done, and look at what is under its header.
const id = sampleDoneId
const statusPath = `/api/replays/${id}`
const reportPath = `/api/replays/${id}/report`

// The report of the frames "Report": 120,000 runs of 24 hours, six groups, three rules.
const sample = sampleReport(id)

// Stands in for the list of replays, where the reader comes from.
function List() {
  return <Link to={`/replays/${id}`}>Open the replay</Link>
}

// Shows the address of the page, so that a spec can read the tab in it.
function Address() {
  const location = useLocation()
  return <p data-testid="address">{location.pathname + location.search}</p>
}

// Stands in for the Back button of the browser.
function Back() {
  const navigate = useNavigate()
  return (
    <button type="button" onClick={() => void navigate(-1)}>
      Back
    </button>
  )
}

function renderAt(path: string) {
  return renderInApp(
    <>
      <Routes>
        <Route path="/" element={<List />} />
        <Route path="/replays/:id" element={<ReplayPage />} />
      </Routes>
      <Address />
      <Back />
    </>,
    path,
  )
}

// Stands in for the App with the done replay of the frames and its report, and opens the page of that replay.
// `report` is what the App answers for the report. `replay` changes fields of the replay.
function open({ tab, report = sample, replay = {} }: { tab?: string; report?: unknown; replay?: Partial<Replay> } = {}) {
  const status = sampleStatus(id)
  const fetched = stubApi({
    [statusPath]: { ...status, replay: { ...status.replay, ...replay } },
    [reportPath]: report,
  })
  renderAt(tab === undefined ? `/replays/${id}` : `/replays/${id}?tab=${tab}`)
  return fetched
}

function withReport(changed: Partial<Report>): Report {
  return { ...sample, ...changed }
}

// The paths of the API that the page asked for, in order.
function asked(fetched: ReturnType<typeof stubApi>): string[] {
  return fetched.mock.calls.map(([input]) => new URL(String(input), 'http://app.test').pathname)
}

function address(): string {
  return screen.getByTestId('address').textContent ?? ''
}

function components(name: string): HTMLElement[] {
  return Array.from(document.querySelectorAll<HTMLElement>(`[data-component="${name}"]`))
}

// One part of the page by its name in the design, once the page shows it.
async function part(name: string): Promise<HTMLElement> {
  return waitFor(() => {
    const found = components(name)
    if (found.length !== 1) throw new Error(`the page has ${found.length} parts named ${name}`)
    return found[0]
  })
}

async function tabs(): Promise<HTMLElement[]> {
  return within(await screen.findByRole('tablist', { name: 'Report' })).getAllByRole('tab')
}

async function tab(name: string): Promise<HTMLElement> {
  return within(await screen.findByRole('tablist', { name: 'Report' })).getByRole('tab', { name })
}

// The tabs that say that they are open. It must be one.
function openTabs(): (string | null)[] {
  return screen.getAllByRole('tab', { selected: true }).map((found) => found.textContent)
}

function texts(elements: Iterable<Element>): (string | null)[] {
  return Array.from(elements).map((element) => element.textContent)
}

// The header of the list of groups. It is for the eye only: a screen reader gets the name of each row.
function listHeader(list: HTMLElement): Element {
  const found = list.querySelectorAll('[aria-hidden="true"]:not(svg)')
  if (found.length !== 1) throw new Error(`the list has ${found.length} headers`)
  return found[0]
}

// The rows of the list of groups: the button of each row.
async function groupRows(): Promise<HTMLElement[]> {
  return within(await part('GroupList')).queryAllByRole('button')
}

// What a row of the list shows: verdict, reason, kind of reason, runs, share, hours.
function rowTexts(row: HTMLElement): (string | null)[] {
  const [verdict, reason, runs, share, hours] = Array.from(row.children)
  return [verdict.textContent, ...texts(reason.children), runs.textContent, share.textContent, hours.textContent]
}

// The reasons of the groups that the list shows, in order.
async function reasons(): Promise<(string | null)[]> {
  return (await groupRows()).map((row) => rowTexts(row)[1])
}

// A table that is built from rows of cells, as the texts of its cells.
function cells(table: HTMLElement): (string | null)[][] {
  return within(table)
    .getAllByRole('row')
    .map((row) => texts(row.children))
}

// The browser of the specs has no clipboard. A spec gives it one to see what the page copies.
function giveClipboard(writeText: (text: string) => Promise<void>) {
  Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })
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

afterEach(() => {
  Reflect.deleteProperty(navigator, 'clipboard')
  vi.useRealTimers()
})

describe('The page of a replay that is done', () => {
  it('shows the report under the header, with its six tabs and the Overview open', async () => {
    const fetched = open()

    const list = await screen.findByRole('tablist', { name: 'Report' })
    expect(list.getAttribute('data-component')).toBe('ReportTabs')
    expect(texts(within(list).getAllByRole('tab'))).toEqual([
      'Overview',
      'Not a Match 6',
      'Rules 3',
      'Coverage 2 gaps',
      'Resources',
      'Hours 24',
    ])
    expect(openTabs()).toEqual(['Overview'])
    expect(address()).toBe(`/replays/${id}`)

    const header = await part('ReplayHeader')
    expect((await part('StateBadge')).textContent).toBe('Done')
    expect(header.textContent).not.toContain('Updates every')
    expect(components('PhaseSteps')).toHaveLength(0)
    // One question for the replay, and one for its report.
    expect(asked(fetched)).toEqual([statusPath, reportPath])
  })

  it('asks for no report while the replay is not done', async () => {
    for (const state of ['queued', 'pulling', 'replaying', 'failed'] as const) {
      const stateId = sampleStateIds[state]
      const fetched = stubApi({ [`/api/replays/${stateId}`]: sampleStatus(stateId) })
      const page = renderAt(`/replays/${stateId}`)
      await part('ReplayHeader')

      expect(asked(fetched)).toEqual([`/api/replays/${stateId}`])
      expect(screen.queryByRole('tablist')).toBeNull()
      page.unmount()
    }
  })

  it('stops asking once the replay is done', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
    const fetched = open()
    await part('VerdictTiles')

    act(() => {
      vi.advanceTimersByTime(60_000)
    })

    expect(asked(fetched)).toEqual([statusPath, reportPath])
  })

  it('shows the report as soon as a running replay is done', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
    const done = sampleStatus(id)
    let answer: ReplayStatus = {
      ...done,
      replay: { ...done.replay, state: 'replaying', finishedAt: null, totals: null },
      progress: sampleStatus(sampleStateIds.replaying).progress,
    }
    const fetched = stubApi({ [statusPath]: () => answer, [reportPath]: sample })
    renderAt(`/replays/${id}`)
    await part('ReplayingPanel')
    expect(asked(fetched)).toEqual([statusPath])

    answer = done
    act(() => {
      vi.advanceTimersByTime(5_000)
    })

    expect(await part('VerdictTiles')).toBeTruthy()
    expect((await part('StateBadge')).textContent).toBe('Done')
    expect(components('ReplayingPanel').concat(components('PhaseSteps'))).toEqual([])
    expect(asked(fetched)).toEqual([statusPath, statusPath, reportPath])
  })

  it('does not ask for the report again when the reader comes back to the replay', async () => {
    const fetched = open()
    await part('VerdictTiles')

    fireEvent.click(within(await part('ReplayHeader')).getByRole('link', { name: 'Replays' }))
    fireEvent.click(await screen.findByRole('link', { name: 'Open the replay' }))

    expect(await part('VerdictTiles')).toBeTruthy()
    // The page asks for the replay again, but the report of a replay that is done does not change.
    await waitFor(() => expect(asked(fetched)).toEqual([statusPath, reportPath, statusPath]))
  })

  it('says that the report is loading until the App gives it', async () => {
    let give: (report: Report) => void = () => {}
    const later = new Promise<Report>((resolve) => {
      give = resolve
    })
    const status = sampleStatus(id)
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) =>
        Response.json(new URL(String(input), 'http://app.test').pathname === reportPath ? await later : status),
      ),
    )
    renderAt(`/replays/${id}`)

    expect(await screen.findByText('Loading the report…')).toBeTruthy()
    expect((await part('StateBadge')).textContent).toBe('Done')
    expect(screen.queryByRole('tablist')).toBeNull()

    await act(async () => {
      give(sample)
      await later
    })

    expect(await part('VerdictTiles')).toBeTruthy()
    expect(screen.queryByText('Loading the report…')).toBeNull()
  })

  it('shows the message of the App when the report is not there, and asks again on "Try again"', async () => {
    let answer: unknown = { status: 404, message: `The report of the replay ${id} is not on the server any more.` }
    const fetched = open({ report: () => answer })

    const alert = await screen.findByRole('alert')
    expect(alert.textContent).toBe(`The report of the replay ${id} is not on the server any more. Try again`)
    // The replay itself is still there: its header stays.
    expect((await part('StateBadge')).textContent).toBe('Done')
    expect(screen.queryByRole('tablist')).toBeNull()
    expect(asked(fetched)).toEqual([statusPath, reportPath])

    answer = sample
    fireEvent.click(within(alert).getByRole('button', { name: 'Try again' }))

    expect(await part('VerdictTiles')).toBeTruthy()
    expect(screen.queryByRole('alert')).toBeNull()
    expect(asked(fetched)).toEqual([statusPath, reportPath, reportPath])
  })

  it('opens the tab that the address names', async () => {
    open({ tab: 'not-a-match' })

    expect(await part('GroupList')).toBeTruthy()
    expect(openTabs()).toEqual(['Not a Match 6'])
    expect(components('VerdictTiles')).toHaveLength(0)
  })

  it('opens the Overview when the address names a tab that the report does not have', async () => {
    open({ tab: 'groups' })

    expect(await part('VerdictTiles')).toBeTruthy()
    expect(openTabs()).toEqual(['Overview'])
  })

  it('opens a tab on a click, and keeps it in the address', async () => {
    const fetched = open()

    fireEvent.click(await tab('Not a Match 6'))

    expect(await part('GroupList')).toBeTruthy()
    expect(openTabs()).toEqual(['Not a Match 6'])
    expect(address()).toBe(`/replays/${id}?tab=not-a-match`)
    expect(components('VerdictTiles')).toHaveLength(0)

    // The Overview is the tab of an address with no tab.
    fireEvent.click(await tab('Overview'))

    expect(await part('VerdictTiles')).toBeTruthy()
    expect(openTabs()).toEqual(['Overview'])
    expect(address()).toBe(`/replays/${id}`)
    // The report does not change, so a tab asks for nothing.
    expect(asked(fetched)).toEqual([statusPath, reportPath])
  })

  it('ties each tab to the one panel, and names the panel after the open tab', async () => {
    open()

    const panel = await screen.findByRole('tabpanel', { name: 'Overview' })
    for (const found of await tabs()) expect(found.getAttribute('aria-controls')).toBe(panel.id)
    expect(panel.getAttribute('aria-labelledby')).toBe((await tab('Overview')).id)

    fireEvent.click(await tab('Hours 24'))

    expect((await screen.findByRole('tabpanel', { name: 'Hours 24' })).id).toBe(panel.id)
  })

  it('lets the Tab key reach the open tab only', async () => {
    open({ tab: 'rules' })

    expect((await tabs()).map((found) => found.tabIndex)).toEqual([-1, -1, 0, -1, -1, -1])
  })

  it('moves along the tabs with the arrow keys, opens the tab it reaches, and takes the focus there', async () => {
    open()
    const first = await tab('Overview')
    first.focus()

    // The key is used up, so that the page does not scroll as well: fireEvent tells so with false.
    expect(fireEvent.keyDown(first, { key: 'ArrowRight' })).toBe(false)

    await waitFor(() => expect(openTabs()).toEqual(['Not a Match 6']))
    expect(document.activeElement).toBe(await tab('Not a Match 6'))
    expect(address()).toBe(`/replays/${id}?tab=not-a-match`)

    fireEvent.keyDown(document.activeElement as Element, { key: 'ArrowLeft' })
    await waitFor(() => expect(openTabs()).toEqual(['Overview']))
    expect(document.activeElement).toBe(first)

    // The row of tabs goes around its two ends.
    fireEvent.keyDown(first, { key: 'ArrowLeft' })
    await waitFor(() => expect(openTabs()).toEqual(['Hours 24']))
    expect(document.activeElement).toBe(await tab('Hours 24'))

    fireEvent.keyDown(document.activeElement as Element, { key: 'ArrowRight' })
    await waitFor(() => expect(openTabs()).toEqual(['Overview']))
  })

  it('goes to the first and the last tab with Home and End, and stays for any other key', async () => {
    open({ tab: 'rules' })
    const rules = await tab('Rules 3')
    rules.focus()

    fireEvent.keyDown(rules, { key: 'End' })
    await waitFor(() => expect(openTabs()).toEqual(['Hours 24']))
    expect(document.activeElement).toBe(await tab('Hours 24'))

    fireEvent.keyDown(document.activeElement as Element, { key: 'Home' })
    await waitFor(() => expect(openTabs()).toEqual(['Overview']))
    expect(document.activeElement).toBe(await tab('Overview'))

    // Any other key is left to the browser.
    for (const key of ['ArrowDown', 'ArrowUp', 'a', ' ', 'PageDown']) {
      expect(fireEvent.keyDown(document.activeElement as Element, { key })).toBe(true)
    }
    expect(openTabs()).toEqual(['Overview'])
    expect(address()).toBe(`/replays/${id}`)
  })

  it('adds no step to the history of the browser for a tab, so Back leaves the replay', async () => {
    stubApi({ [statusPath]: sampleStatus(id), [reportPath]: sample })
    renderAt('/')
    fireEvent.click(screen.getByRole('link', { name: 'Open the replay' }))

    fireEvent.click(await tab('Not a Match 6'))
    fireEvent.click(await tab('Hours 24'))
    await waitFor(() => expect(address()).toBe(`/replays/${id}?tab=hours`))

    fireEvent.click(screen.getByRole('button', { name: 'Back' }))

    await waitFor(() => expect(address()).toBe('/'))
    expect(screen.getByRole('link', { name: 'Open the replay' })).toBeTruthy()
  })

  it('copies the address with the open tab, so that a shared link opens the same tab', async () => {
    const copied: string[] = []
    giveClipboard(async (text) => {
      copied.push(text)
    })
    open({ tab: 'not-a-match' })
    await part('GroupList')
    const button = within(await part('ReplayHeader')).getByRole('button', { name: 'Copy link' })

    fireEvent.click(button)
    await waitFor(() => expect(copied).toHaveLength(1))

    fireEvent.click(await tab('Overview'))
    await part('VerdictTiles')
    fireEvent.click(button)
    await waitFor(() => expect(copied).toHaveLength(2))

    expect(copied).toEqual([
      `${window.location.origin}/replays/${id}?tab=not-a-match`,
      `${window.location.origin}/replays/${id}`,
    ])
  })

  it('shows each of the four other tabs under its name, with the data of the report', async () => {
    open()
    const others: [string, string, string][] = [
      ['Rules 3', 'RulesTable', 'ignore-priced-at'],
      ['Coverage 2 gaps', 'SourceView', 'replay/fixture/PricingAgent.scala'],
      ['Resources', 'SettingsList', 'warehouse.maxConcurrentQueries'],
      ['Hours 24', 'HoursTable', '1 Dec 23:00'],
    ]

    for (const [name, component, text] of others) {
      fireEvent.click(await tab(name))

      const panel = await screen.findByRole('tabpanel', { name })
      expect(within(panel).getByText(text)).toBeTruthy()
      expect(panel.contains(await part(component))).toBe(true)
    }
  })

  it('names the zone of the replay at the hours of the tab Hours', async () => {
    open({ tab: 'hours', replay: { zone: 'Asia/Bangkok' } })

    expect(within(await part('HoursTable')).getAllByRole('columnheader')[0].textContent).toBe('Hour (Asia/Bangkok)')
  })

  it('has no link to the page of the framework, which names things in other words', async () => {
    open()

    for (const name of ['Overview', 'Not a Match 6', 'Rules 3', 'Coverage 2 gaps', 'Resources', 'Hours 24']) {
      fireEvent.click(await tab(name))
      const panel = await screen.findByRole('tabpanel', { name })
      expect(within(panel).queryAllByRole('link')).toEqual([])
      expect(panel.innerHTML).not.toContain('report.html')
    }
  })

  it('keeps the component names of the design', async () => {
    const names = [
      'ReportTabs',
      'VerdictTiles',
      'VerdictBar',
      'NotAMatchPerHourChart',
      'SignOffList',
      'LargestGroupsTable',
      'CoverageCard',
      'TimeAndMemoryCard',
      'GroupFilters',
      'GroupList',
      'GroupRow',
      'GroupDetails',
      'RulesTable',
      'CoverageSummary',
      'FileList',
      'GapList',
      'SourceView',
      'ResourceChart',
      'SettingsList',
      'HoursTable',
    ]
    const shown = () => names.map((name) => `${name} ${components(name).length}`).filter((line) => !line.endsWith(' 0'))
    open()
    await part('VerdictTiles')

    expect(shown()).toEqual([
      'ReportTabs 1',
      'VerdictTiles 1',
      'VerdictBar 1',
      'NotAMatchPerHourChart 1',
      'SignOffList 1',
      'LargestGroupsTable 1',
      'CoverageCard 1',
      'TimeAndMemoryCard 1',
    ])

    fireEvent.click(await tab('Not a Match 6'))
    await part('GroupList')
    expect(shown()).toEqual(['ReportTabs 1', 'GroupFilters 1', 'GroupList 1', 'GroupRow 6'])

    fireEvent.click((await groupRows())[0])
    expect(shown()).toEqual(['ReportTabs 1', 'GroupFilters 1', 'GroupList 1', 'GroupRow 6', 'GroupDetails 1'])

    fireEvent.click(await tab('Rules 3'))
    expect(shown()).toEqual(['ReportTabs 1', 'RulesTable 1'])

    fireEvent.click(await tab('Coverage 2 gaps'))
    expect(shown()).toEqual(['ReportTabs 1', 'CoverageSummary 1', 'FileList 1', 'GapList 1', 'SourceView 1'])

    fireEvent.click(await tab('Resources'))
    expect(shown()).toEqual(['ReportTabs 1', 'ResourceChart 4', 'SettingsList 1'])

    fireEvent.click(await tab('Hours 24'))
    expect(shown()).toEqual(['ReportTabs 1', 'HoursTable 1'])
  })
})

describe('The tab Overview with the sample data of the design', () => {
  it('shows all recorded runs, then the share and the count of each verdict', async () => {
    open()

    const tiles = await part('VerdictTiles')
    expect(Array.from(tiles.firstElementChild?.children ?? []).map((tile) => texts(tile.children))).toEqual([
      ['Recorded runs', '120K', '120,000 in 24 hours'],
      ['Match', '98.53%', '118,240 runs'],
      ['Expected difference', '1.09%', '1,310 runs · 1 group'],
      ['Mismatch', '0.34%', '402 runs · 3 groups'],
      ["Couldn't replay", '0.040%', '48 runs · 2 groups'],
    ])
    // Every tile has its icon next to its word, so that colour is not the only sign.
    expect(tiles.querySelectorAll('svg')).toHaveLength(5)
  })

  it('shows the four verdicts as one bar, and names the counts for a screen reader', async () => {
    open()

    const bar = within(await part('VerdictTiles')).getByRole('img', {
      name: "Match 118,240, Expected difference 1,310, Mismatch 402, Couldn't replay 48",
    })
    expect(bar.getAttribute('data-component')).toBe('VerdictBar')
    const pieces = Array.from(bar.children) as HTMLElement[]
    // Match takes the room that the others leave. A small share keeps a width that shows.
    expect(pieces.map((piece) => [piece.style.width, piece.style.minWidth])).toEqual([
      ['', '10px'],
      ['1.09%', '10px'],
      ['0.34%', '6px'],
      ['0.04%', '4px'],
    ])
  })

  it('draws the runs that are not a Match as one bar for each hour, and names the zone of the hours', async () => {
    open()

    const chart = await part('NotAMatchPerHourChart')
    expect(within(chart).getByRole('heading', { level: 2 }).textContent).toBe('Not a Match, per hour (UTC)')
    expect(chart.textContent).toContain('1,760 of 120,000 runs')
    expect(chart.textContent).toContain("MismatchCouldn't replayExpected difference")
    const plot = within(chart).getByRole('img', {
      name: 'Runs that are not a Match for each of the 24 hours. Highest at 14:00 with 192 runs.',
    })
    const bars = Array.from(plot.querySelectorAll<HTMLElement>('[title]'))
    expect(bars).toHaveLength(24)
    expect(bars[14].title).toBe("14:00 · Mismatch 99 · Couldn't replay 9 · Expected difference 84")
    // The axis ends at 200 runs and the plot is 200 px high: one run is one pixel.
    const heights = (bar: HTMLElement) => (Array.from(bar.children) as HTMLElement[]).map((piece) => piece.style.height)
    expect(heights(bars[14])).toEqual(['99px', '9px', '84px'])
    // An hour draws only the verdicts that it has.
    expect(bars[0].title).toBe("00:00 · Mismatch 0 · Couldn't replay 0 · Expected difference 49")
    expect(heights(bars[0])).toEqual(['49px'])
    expect(heights(bars[1])).toEqual(['2px', '57px'])
    expect(bars[0].parentElement?.style.gap).toBe('4px')
  })

  it('writes the axis and the hours of the frame next to the bars', async () => {
    open()

    const chart = await part('NotAMatchPerHourChart')
    // The two rows of numbers are for the eye. A screen reader gets the label of the plot.
    const [axis, hours] = Array.from(chart.querySelectorAll('[aria-hidden="true"]')).filter(
      (found) => found.tagName === 'DIV',
    )
    expect(texts(axis.children)).toEqual(['200', '150', '100', '50', '0'])
    expect(texts(hours.children)).toEqual(['00:00', '03:00', '06:00', '09:00', '12:00', '15:00', '18:00', '21:00'])
  })

  it('lists what a reviewer must know before sign-off, each fact with its mark', async () => {
    open()

    const list = await part('SignOffList')
    expect(within(list).getByRole('heading', { level: 2 }).textContent).toBe('Sign-off')
    const items = within(list).getAllByRole('listitem')
    expect(items.map((item) => texts(item.lastElementChild?.children ?? []))).toEqual([
      ['All 24 hours finished', '120,000 runs replayed'],
      ['402 runs are a Mismatch', '3 groups. Fix the new path, or cover it with an approved rule.'],
      ['48 runs could not be replayed', '2 groups, 0.040% of all runs'],
      ['Coverage: no verdict', 'The window is 1 full day. At least 3 are needed.'],
      ['1 approved rule never used', 'Candidate to delete: mask-trace-id'],
      ['1 rule only proposed', 'expected-rounding would cover 28 runs'],
    ])
    for (const item of items) expect(item.querySelectorAll('svg')).toHaveLength(1)
  })

  it('shows the six largest groups in a table, the largest first', async () => {
    open()

    const card = await part('LargestGroupsTable')
    expect(within(card).getByRole('heading', { level: 2 }).textContent).toBe('Largest groups')
    const rows = within(within(card).getByRole('table')).getAllByRole('row')
    expect(texts(rows[0].children)).toEqual(['Reason', 'Verdict', 'Runs', 'Share'])
    expect(
      rows.slice(1).map((row) => {
        const [reason, ...rest] = Array.from(row.children)
        return [...texts(reason.children), ...texts(rest)]
      }),
    ).toEqual([
      ['ignore-priced-at', 'approved rules', 'Expected difference', '1,310', '1.09%'],
      ['state /lines/*/status changed', 'difference', 'Mismatch', '310', '0.26%'],
      ['call price.quote missing', 'difference', 'Mismatch', '64', '0.053%'],
      ['after price.quote', 'timeout', "Couldn't replay", '30', '0.025%'],
      ['state /lines/*/total changed', 'difference', 'Mismatch', '28', '0.023%'],
      ['unreadable recorded run', 'bad input', "Couldn't replay", '18', '0.015%'],
    ])
    // Every verdict has its icon next to its word.
    expect(card.querySelectorAll('tbody svg')).toHaveLength(6)
  })

  it('shows how much of the code the runs covered, and the verdict of the framework', async () => {
    open()

    const card = await part('CoverageCard')
    expect(within(card).getByRole('heading', { level: 2 }).textContent).toBe('Coverage')
    expect(card.textContent).toContain('86.67%')
    expect(card.textContent).toContain('13 of 15 lines with code fully run · verdict: no verdict')
    const bar = within(card).getByRole('img', { name: 'Covered 13, partly run 1, never run 1' })
    expect((Array.from(bar.children) as HTMLElement[]).map((piece) => piece.style.flexGrow)).toEqual(['13', '1', '1'])
    expect(card.textContent).toContain('covered 13partly run 1never run 1')
  })

  it('shows what the replay cost in time, memory and disk', async () => {
    open()

    const card = await part('TimeAndMemoryCard')
    expect(within(card).getByRole('heading', { level: 2 }).textContent).toBe('Time and memory')
    const facts = card.querySelector('dl')
    expect(texts(facts?.querySelectorAll('dt') ?? [])).toEqual([
      'Wall time',
      'Sync, all workers',
      'Replay, all workers',
      'Peak memory, all JVMs',
      'Peak heap of a worker',
      'Peak disk use',
    ])
    // The wall time runs from the start of the replay to its end: 09:15:05 to 09:32:05.
    expect(texts(facts?.querySelectorAll('dd') ?? [])).toEqual([
      '17.0 min',
      '23.4 min',
      '46.6 min',
      '4,045 MB',
      '722 MB',
      '1,480 MB',
    ])
  })

  it('opens the tab with the details from each card, and takes the focus to that tab', async () => {
    const links: [string, string, string, string][] = [
      ['NotAMatchPerHourChart', 'Hours', 'Hours 24', 'hours'],
      ['LargestGroupsTable', 'Open the groups', 'Not a Match 6', 'not-a-match'],
      ['CoverageCard', 'Open the source', 'Coverage 2 gaps', 'coverage'],
      ['TimeAndMemoryCard', 'Charts', 'Resources', 'resources'],
    ]
    for (const [card, link, name, key] of links) {
      open()

      fireEvent.click(within(await part(card)).getByRole('button', { name: link }))

      await waitFor(() => expect(openTabs()).toEqual([name]))
      expect(document.activeElement).toBe(await tab(name))
      expect(address()).toBe(`/replays/${id}?tab=${key}`)
      cleanup()
    }
  })
})

describe('The tab Not a Match with the sample data of the design', () => {
  it('lists the six groups, the largest first, and all of them closed', async () => {
    open({ tab: 'not-a-match' })

    const list = await part('GroupList')
    expect(texts(listHeader(list).children)).toEqual(['Verdict', 'Reason', 'Runs', 'Share', 'Hours (UTC)', ''])
    const rows = await groupRows()
    expect(rows.map(rowTexts)).toEqual([
      ['Expected difference', 'ignore-priced-at', 'approved rules', '1,310', '1.09%', '00:00 → 23:00'],
      ['Mismatch', 'state /lines/*/status changed', 'difference', '310', '0.26%', '08:00 → 19:00'],
      ['Mismatch', 'call price.quote missing', 'difference', '64', '0.053%', '13:00 → 14:00'],
      ["Couldn't replay", 'after price.quote', 'timeout', '30', '0.025%', '13:00 → 15:00'],
      ['Mismatch', 'state /lines/*/total changed', 'difference', '28', '0.023%', '02:00 → 20:00'],
      ["Couldn't replay", 'unreadable recorded run', 'bad input', '18', '0.015%', '01:00 → 21:00'],
    ])
    expect(rows.map((row) => row.getAttribute('aria-expanded'))).toEqual(Array(6).fill('false'))
    expect(components('GroupDetails')).toHaveLength(0)
    expect(list.lastElementChild?.textContent).toBe('6 groups')
    // Every row has the icon of its verdict, and the arrow that opens it.
    for (const row of rows) expect(row.querySelectorAll('svg')).toHaveLength(2)
  })

  it('names the numbers of a row for a screen reader, since the header of the list is not read out', async () => {
    open({ tab: 'not-a-match' })

    const list = await part('GroupList')
    expect(listHeader(list).textContent).toBe('VerdictReasonRunsShareHours (UTC)')
    expect((await groupRows()).slice(0, 2).map((row) => row.getAttribute('aria-label'))).toEqual([
      'Expected difference: ignore-priced-at, approved rules. 1,310 runs, 1.09% of all runs. Hours 00:00 to 23:00.',
      'Mismatch: state /lines/*/status changed, difference. 310 runs, 0.26% of all runs. Hours 08:00 to 19:00.',
    ])
  })

  it('says under the filters that a value shows only for a field on the allowlist', async () => {
    open({ tab: 'not-a-match' })

    await part('GroupList')
    expect(
      screen.getByText(
        'A value shows only when its field is on the allowlist. Other fields show their type, like string(20).',
      ),
    ).toBeTruthy()
  })

  it('opens a group on a click: the differences of its first run, and its run ids', async () => {
    open({ tab: 'not-a-match' })
    const row = (await groupRows())[1]

    fireEvent.click(row)

    expect(row.getAttribute('aria-expanded')).toBe('true')
    const details = await part('GroupDetails')
    // The details belong to the row that was opened.
    expect(row.parentElement?.contains(details)).toBe(true)
    // The status of a line is on the allowlist, so its two values show.
    expect(cells(within(details).getByRole('table', { name: 'Differences of the first run' }))).toEqual([
      ['Path', 'Change', 'Recorded', 'Replayed', 'Rule'],
      ['state /lines/0/status', 'changed', '"PRICED"', '"REJECTED"', '—'],
    ])
    // A long list of run ids scrolls inside its box, so the keyboard reaches the box. Its title names it.
    const ids = within(details).getByRole('group', { name: 'Run ids (5 of 310)' })
    expect(ids.textContent).toBe('run-48213907, run-48213944, run-48214102, run-48214356, run-48214871')
    expect(ids.tabIndex).toBe(0)
    expect(details.textContent).not.toContain('Why the first run')
  })

  it('closes an open group on the next click', async () => {
    open({ tab: 'not-a-match' })
    const row = (await groupRows())[1]
    fireEvent.click(row)
    await part('GroupDetails')

    fireEvent.click(row)

    expect(row.getAttribute('aria-expanded')).toBe('false')
    expect(components('GroupDetails')).toHaveLength(0)
  })

  it('shows the type in place of the value of a field that is not on the allowlist', async () => {
    open({ tab: 'not-a-match' })

    // The first group: the time of a line. The fifth: the total of a line.
    const rows = await groupRows()
    fireEvent.click(rows[0])
    fireEvent.click(rows[4])

    const [first, fifth] = components('GroupDetails')
    expect(cells(within(first).getByRole('table'))[1]).toEqual([
      'state /lines/0/pricedAt',
      'changed',
      'string(20)',
      'string(20)',
      'ignore-priced-at',
    ])
    // The rule that would cover the total is only proposed, so the column Rule does not name it.
    expect(cells(within(fifth).getByRole('table'))[1]).toEqual(['state /lines/0/total', 'changed', 'decimal', 'decimal', '—'])
  })

  it('shows a missing call with a dash for the side that has nothing', async () => {
    open({ tab: 'not-a-match' })

    fireEvent.click((await groupRows())[2])

    expect(cells(within(await part('GroupDetails')).getByRole('table'))[1]).toEqual([
      'call price.quote',
      'missing',
      'object(3)',
      '—',
      '—',
    ])
  })

  it('says why a run could not be replayed, in place of differences', async () => {
    open({ tab: 'not-a-match' })
    const rows = await groupRows()

    fireEvent.click(rows[3])
    fireEvent.click(rows[5])

    const [timeout, badInput] = components('GroupDetails')
    expect(within(timeout).queryByRole('table')).toBeNull()
    expect(timeout.textContent).toContain(
      'Why the first run could not be replayedNo answer after price.quote within the run time limit of 5000 ms.',
    )
    expect(timeout.textContent).toContain('Run ids (5 of 30)')
    expect(badInput.textContent).toContain(
      'Why the first run could not be replayedThe recorded run could not be read, so it was not replayed.',
    )
  })

  it('has a chip for all groups and one for each verdict, with the count of its groups', async () => {
    open({ tab: 'not-a-match' })

    const chips = within(within(await part('GroupFilters')).getByRole('group', { name: 'Verdict' })).getAllByRole('button')
    expect(texts(chips)).toEqual(['All 6', 'Expected difference 1', 'Mismatch 3', "Couldn't replay 2"])
    expect(chips.map((chip) => chip.getAttribute('aria-pressed'))).toEqual(['true', 'false', 'false', 'false'])
    // The chip of a verdict has the icon of that verdict.
    expect(chips.map((chip) => chip.querySelectorAll('svg').length)).toEqual([0, 1, 1, 1])
  })

  it('keeps the groups of one verdict on a click on its chip, and all groups on "All"', async () => {
    open({ tab: 'not-a-match' })
    const filters = await part('GroupFilters')
    const chip = (name: string) => within(filters).getByRole('button', { name })

    fireEvent.click(chip('Mismatch 3'))

    expect(await reasons()).toEqual([
      'state /lines/*/status changed',
      'call price.quote missing',
      'state /lines/*/total changed',
    ])
    expect(chip('Mismatch 3').getAttribute('aria-pressed')).toBe('true')
    expect(chip('All 6').getAttribute('aria-pressed')).toBe('false')
    expect(components('GroupList')[0].lastElementChild?.textContent).toBe('3 of 6 groups')

    fireEvent.click(chip("Couldn't replay 2"))
    expect(await reasons()).toEqual(['after price.quote', 'unreadable recorded run'])

    fireEvent.click(chip('Expected difference 1'))
    expect(await reasons()).toEqual(['ignore-priced-at'])
    expect(components('GroupList')[0].lastElementChild?.textContent).toBe('1 of 6 groups')

    fireEvent.click(chip('All 6'))
    expect(await reasons()).toHaveLength(6)
    expect(components('GroupList')[0].lastElementChild?.textContent).toBe('6 groups')
  })

  it('filters the groups by a word of the reason, the path, the rule or the hour', async () => {
    open({ tab: 'not-a-match' })
    const search = within(await part('GroupFilters')).getByRole('searchbox', { name: 'Filter groups' })
    expect(search.getAttribute('placeholder')).toBe('Filter by reason, path, rule or hour')
    const find = (value: string) => fireEvent.change(search, { target: { value } })

    find('price.quote')
    expect(await reasons()).toEqual(['call price.quote missing', 'after price.quote'])
    expect(components('GroupList')[0].lastElementChild?.textContent).toBe('2 of 6 groups')

    // A path of a difference, a rule id, and an hour.
    find('pricedAt')
    expect(await reasons()).toEqual(['ignore-priced-at'])
    find('/lines/0/total')
    expect(await reasons()).toEqual(['state /lines/*/total changed'])
    find('21:00')
    expect(await reasons()).toEqual(['unreadable recorded run'])

    find('')
    expect(await reasons()).toHaveLength(6)
  })

  it('applies the chip and the search together, and says so when no group is left', async () => {
    open({ tab: 'not-a-match' })
    const filters = await part('GroupFilters')
    const search = within(filters).getByRole('searchbox', { name: 'Filter groups' })

    fireEvent.click(within(filters).getByRole('button', { name: "Couldn't replay 2" }))
    fireEvent.change(search, { target: { value: 'price.quote' } })
    expect(await reasons()).toEqual(['after price.quote'])

    fireEvent.change(search, { target: { value: 'no such reason' } })

    const list = components('GroupList')[0]
    expect(await groupRows()).toEqual([])
    expect(within(list).getByText('No group matches this filter.')).toBeTruthy()
    expect(list.lastElementChild?.textContent).toBe('0 of 6 groups')
    // The counts on the chips are the counts of the report. A search does not change them.
    expect(texts(within(filters).getAllByRole('button'))).toEqual([
      'All 6',
      'Expected difference 1',
      'Mismatch 3',
      "Couldn't replay 2",
    ])
  })

  it('keeps a group open while a filter hides it', async () => {
    open({ tab: 'not-a-match' })
    const filters = await part('GroupFilters')
    fireEvent.click((await groupRows())[1])
    await part('GroupDetails')

    fireEvent.click(within(filters).getByRole('button', { name: 'Expected difference 1' }))
    expect(components('GroupDetails')).toHaveLength(0)

    fireEvent.click(within(filters).getByRole('button', { name: 'All 6' }))

    expect((await groupRows()).map((row) => row.getAttribute('aria-expanded'))).toEqual([
      'false',
      'true',
      'false',
      'false',
      'false',
      'false',
    ])
    expect((await part('GroupDetails')).textContent).toContain('Run ids (5 of 310)')
  })
})

describe('The report in other cases', () => {
  const allMatch = withReport({
    totals: { runs: 120000, match: 120000, expected: 0, mismatch: 0, couldnt: 0 },
    groups: [],
    hours: sample.hours.map((hour) => ({
      ...hour,
      counts: { ...hour.counts, match: hour.counts.runs, expected: 0, mismatch: 0, couldnt: 0 },
    })),
  })

  it('says on the Overview that every recorded run is a Match, in place of the chart and of the table', async () => {
    open({ report: allMatch })

    const chart = await part('NotAMatchPerHourChart')
    // The title, the count, and the sentence: there are no bars, so there is no legend and no axis.
    expect(chart.textContent).toBe('Not a Match, per hour (UTC)0 of 120,000 runsHoursEvery recorded run is a Match.')
    expect(within(chart).queryByRole('img')).toBeNull()
    const card = await part('LargestGroupsTable')
    expect(within(card).getByText('Every recorded run is a Match.')).toBeTruthy()
    expect(within(card).queryByRole('table')).toBeNull()
    expect(texts(await tabs())[1]).toBe('Not a Match 0')
    // The bar is all Match.
    expect((await part('VerdictBar')).children).toHaveLength(1)
  })

  it('says on the tab Not a Match that every recorded run is a Match', async () => {
    open({ tab: 'not-a-match', report: allMatch })

    const list = await part('GroupList')
    expect(within(list).getByText('Every recorded run is a Match.')).toBeTruthy()
    expect(list.lastElementChild?.textContent).toBe('0 groups')
    expect(texts(within(await part('GroupFilters')).getAllByRole('button'))).toEqual([
      'All 0',
      'Expected difference 0',
      'Mismatch 0',
      "Couldn't replay 0",
    ])
  })

  it('sorts the groups by their runs, and shows the six largest on the Overview and all of them on Not a Match', async () => {
    const sizes = [5, 80, 13, 2100, 40, 1, 310, 7]
    const groups = sizes.map((runs, index) =>
      group({ verdict: index % 2 === 0 ? 'mismatch' : 'couldnt', reason: `reason ${index + 1}`, runs }),
    )
    open({ report: withReport({ groups }) })

    const rows = within(within(await part('LargestGroupsTable')).getByRole('table')).getAllByRole('row')
    expect(rows.slice(1).map((row) => row.children[2].textContent)).toEqual(['2,100', '310', '80', '40', '13', '7'])
    expect(rows[1].children[0].firstElementChild?.textContent).toBe('reason 4')

    fireEvent.click(await tab('Not a Match 8'))

    expect((await groupRows()).map((row) => rowTexts(row)[3])).toEqual(['2,100', '310', '80', '40', '13', '7', '5', '1'])
  })

  it('draws no piece of the coverage bar for a kind of line that the code does not have', async () => {
    const lines = Array.from({ length: 15 }, (_, index) => index + 1)
    const files = [{ path: 'replay/fixture/PricingAgent.scala', covered: lines, partlyRun: [], neverRun: [], source: [] }]
    const coverage = { ...sample.coverage, verdict: 'covered', why: [], coveredLines: 15, gapCount: 0, gaps: [], files }
    open({ report: withReport({ coverage }) })

    const card = await part('CoverageCard')
    expect(card.textContent).toContain('100.00%')
    expect(card.textContent).toContain('15 of 15 lines with code fully run · verdict: covered')
    expect(within(card).getByRole('img', { name: 'Covered 15, partly run 0, never run 0' }).children).toHaveLength(1)
    // The legend still names all three kinds.
    expect(card.textContent).toContain('covered 15partly run 0never run 0')
    expect(texts(await tabs())[3]).toBe('Coverage 0 gaps')
  })

  it('takes the wall time from the start and the end of the replay, which has the pull in it', async () => {
    // The report of the framework says 17 minutes. The replay took 20 minutes from its start to its end.
    open({ replay: { startedAt: '2026-12-02T09:15:05Z', finishedAt: '2026-12-02T09:35:05Z' } })

    expect((await part('TimeAndMemoryCard')).querySelector('dd')?.textContent).toBe('20.0 min')
  })

  it('takes the wall time of the report when the App does not know when the replay started', async () => {
    open({ replay: { startedAt: null }, report: withReport({ timings: { ...sample.timings, wallMs: 75_000 } }) })

    expect((await part('TimeAndMemoryCard')).querySelector('dd')?.textContent).toBe('75.0 s')
  })

  it('says so when coverage was not measured, with no link and no count of gaps', async () => {
    const coverage = { ...sample.coverage, measured: false, lines: 0, coveredLines: 0, gapCount: 0, gaps: [], files: [] }
    open({ report: withReport({ coverage: { ...coverage, verdict: 'no verdict', why: ['coverage was not measured'] } }) })

    const card = await part('CoverageCard')
    expect(within(card).getByText('Coverage was not measured in this replay.')).toBeTruthy()
    expect(within(card).queryByRole('button')).toBeNull()
    expect(within(card).queryByRole('img')).toBeNull()
    expect(texts(await tabs())[3]).toBe('Coverage')
  })

  it('names the zone of the replay at the hours of the chart and of the list', async () => {
    open({ replay: { zone: 'Asia/Bangkok' } })
    const chart = await part('NotAMatchPerHourChart')
    expect(within(chart).getByRole('heading', { level: 2 }).textContent).toBe('Not a Match, per hour (Asia/Bangkok)')

    fireEvent.click(await tab('Not a Match 6'))

    expect(listHeader(await part('GroupList')).lastElementChild?.previousElementSibling?.textContent).toBe(
      'Hours (Asia/Bangkok)',
    )
  })

  it('draws one bar for each day of a time range of more than 72 hours, and says "per day"', async () => {
    const hours = Array.from({ length: 96 }, (_, index) => ({
      ...sample.hours[index % 24],
      hour: `2026120${1 + Math.floor(index / 24)}${String(index % 24).padStart(2, '0')}`,
    }))
    open({ report: withReport({ hours }) })

    const chart = await part('NotAMatchPerHourChart')
    expect(within(chart).getByRole('heading', { level: 2 }).textContent).toBe('Not a Match, per day (UTC)')
    const bars = Array.from(within(chart).getByRole('img').querySelectorAll<HTMLElement>('[title]'))
    expect(bars.map((bar) => bar.title)).toEqual(
      ['1 Dec', '2 Dec', '3 Dec', '4 Dec'].map(
        (day) => `${day} · Mismatch 402 · Couldn't replay 48 · Expected difference 1,310`,
      ),
    )
  })

  it('keeps a part of a bar one pixel high when it stands for a few runs among many', async () => {
    const counts = (mismatch: number, couldnt: number) => ({ runs: 5000, match: 5000 - mismatch - couldnt, expected: 0, mismatch, couldnt })
    const hours = [
      { ...sample.hours[0], counts: counts(1500, 1) },
      { ...sample.hours[1], counts: counts(1, 0) },
    ]
    open({ report: withReport({ hours }) })

    const chart = await part('NotAMatchPerHourChart')
    const bars = Array.from(within(chart).getByRole('img').querySelectorAll<HTMLElement>('[title]'))
    const heights = (bar: HTMLElement) => (Array.from(bar.children) as HTMLElement[]).map((piece) => piece.style.height)
    // The axis ends at 2,000 runs: 1,500 runs are 150 of the 200 pixels.
    expect(heights(bars[0])).toEqual(['150px', '1px'])
    expect(heights(bars[1])).toEqual(['1px'])
  })

  it('puts the bars of more than 36 hours closer together', async () => {
    const hours = Array.from({ length: 48 }, (_, index) => ({
      ...sample.hours[index % 24],
      hour: `2026120${1 + Math.floor(index / 24)}${String(index % 24).padStart(2, '0')}`,
    }))
    open({ report: withReport({ hours }) })

    const chart = await part('NotAMatchPerHourChart')
    expect(within(chart).getByRole('heading', { level: 2 }).textContent).toBe('Not a Match, per hour (UTC)')
    const bars = Array.from(within(chart).getByRole('img').querySelectorAll<HTMLElement>('[title]'))
    expect(bars).toHaveLength(48)
    expect(bars[0].parentElement?.style.gap).toBe('2px')
    // An hour is named with its day once the time range has two days.
    expect(bars[38].title).toBe("2 Dec 14:00 · Mismatch 99 · Couldn't replay 9 · Expected difference 84")
  })

  it('names the day of the hours of a group when the time range has more than one day', async () => {
    const hours = [...sample.hours, { ...sample.hours[0], hour: '2026120200' }]
    const groups = [group({ firstHour: '2026120123', lastHour: '2026120200' })]
    open({ tab: 'not-a-match', report: withReport({ hours, groups }) })

    const [row] = await groupRows()
    expect(rowTexts(row)[5]).toBe('1 Dec 23:00 → 2 Dec 00:00')
    // The hours are two parts. In a narrow column the line breaks between them, not inside a time.
    expect(texts(row.children[4].children)).toEqual(['1 Dec 23:00 →', '2 Dec 00:00'])
    expect(row.getAttribute('aria-label')).toContain('Hours 1 Dec 23:00 to 2 Dec 00:00.')
  })

  it('writes the hour of a group once when all its runs are of one hour', async () => {
    const groups = [group({ firstHour: '2026120113', lastHour: '2026120113' })]
    open({ tab: 'not-a-match', report: withReport({ groups }) })

    const [row] = await groupRows()
    expect(rowTexts(row)[5]).toBe('13:00')
    expect(row.getAttribute('aria-label')).toContain('Hours 13:00.')
  })

  it('shows a verdict that it does not know as it is, and a group with no run ids without that part', async () => {
    const groups = [
      group({ verdict: 'skipped', reasonKind: 'not sampled', reason: 'one run in ten', runs: 12, runIds: [] }),
      group({ verdict: 'couldnt', reasonKind: 'unit failed', reason: 'the worker stopped', runs: 7, runIds: [] }),
    ]
    open({ tab: 'not-a-match', report: withReport({ groups }) })

    const rows = await groupRows()
    expect(rowTexts(rows[0])).toEqual(['skipped', 'one run in ten', 'not sampled', '12', '0.010%', '13:00 → 15:00'])
    fireEvent.click(rows[0])
    fireEvent.click(rows[1])

    // A group of a failed hour has no run ids. Its details say why it has no differences.
    const [unknown, failed] = components('GroupDetails')
    expect(unknown.textContent).toBe('The report has no details of this group.')
    expect(failed.textContent).toBe(
      'Why the first run could not be replayedThe replay itself failed, so the run was not compared.',
    )
  })

  it('shows every run id that the report kept for a group', async () => {
    const runIds = Array.from({ length: 1000 }, (_, index) => `run-${index + 1}`)
    open({ tab: 'not-a-match', report: withReport({ groups: [group({ runs: 4200, runIds })] }) })

    fireEvent.click((await groupRows())[0])

    const details = await part('GroupDetails')
    expect(details.textContent).toContain('Run ids (1,000 of 4,200)')
    expect(details.textContent).toContain('run-1, run-2, run-3')
    expect(details.textContent?.endsWith('run-999, run-1000')).toBe(true)
    // A line can break between two ids only: there is one break point after each id but the last.
    const ids = within(details).getByRole('group', { name: 'Run ids (1,000 of 4,200)' })
    expect(ids.querySelectorAll('wbr')).toHaveLength(999)
    expect(ids.firstChild?.textContent).toBe('run-1, ')
    expect(ids.firstChild?.nextSibling?.nodeName).toBe('WBR')
  })

  it('shows the recorded runs in full when they are few, and does not repeat the count under them', async () => {
    const totals = { runs: 64812, match: 64790, expected: 0, mismatch: 19, couldnt: 3 }
    open({ report: withReport({ totals }) })

    const tiles = await part('VerdictTiles')
    expect(texts(tiles.firstElementChild?.firstElementChild?.children ?? [])).toEqual([
      'Recorded runs',
      '64,812',
      'in 24 hours',
    ])
    // No run is an Expected difference, so the bar has no piece for it.
    expect((await part('VerdictBar')).children).toHaveLength(3)
  })
})

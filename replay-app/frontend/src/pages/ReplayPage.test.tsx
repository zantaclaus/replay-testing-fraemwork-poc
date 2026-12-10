import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { Route, Routes } from 'react-router'
import type { Replay, ReplayStatus } from '../api.ts'
import { renderInApp, stubApi } from '../test/render.tsx'
import { sampleAgainId, sampleStateIds, sampleStatus } from '../test/sample.ts'
import ReplayPage from './ReplayPage.tsx'

// The page reads the replay id from its address, so it is rendered at the address of a replay.
function renderPage(id: string) {
  return renderInApp(
    <Routes>
      <Route path="/replays/:id" element={<ReplayPage />} />
    </Routes>,
    `/replays/${id}`,
  )
}

// Stands in for the App with one replay, and opens the page of that replay.
function open(status: ReplayStatus) {
  const fetched = stubApi({ [`/api/replays/${status.replay.id}`]: status })
  renderPage(status.replay.id)
  return fetched
}

// The sample replay of one state, with some fields of the answer changed.
function sample(state: keyof typeof sampleStateIds, changed: Partial<ReplayStatus> = {}): ReplayStatus {
  return { ...sampleStatus(sampleStateIds[state]), ...changed }
}

function withReplay(status: ReplayStatus, changed: Partial<Replay>): ReplayStatus {
  return { ...status, replay: { ...status.replay, ...changed } }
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

// The facts of the header: for each one its label, then its lines.
function facts(header: HTMLElement): (string | null)[][] {
  return Array.from(header.querySelectorAll('dl > div')).map((fact) =>
    Array.from(fact.querySelectorAll('dt, dd')).map((line) => line.textContent),
  )
}

// What a row of steps tells: for each step its mark and its word, and which one is the step of the replay.
function steps(row: HTMLElement): { texts: (string | null)[]; current: (string | null)[] } {
  const items = within(row).getAllByRole('listitem')
  return {
    texts: items.map((item) => item.textContent),
    current: items.filter((item) => item.getAttribute('aria-current') === 'step').map((item) => item.textContent),
  }
}

// The browser of the specs has no clipboard. A spec gives it one to see what the page copies.
function giveClipboard(writeText: (text: string) => Promise<void>) {
  Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })
}

afterEach(() => {
  Reflect.deleteProperty(navigator, 'clipboard')
  vi.useRealTimers()
})

describe('ReplayPage with the sample data of the design', () => {
  it('shows the replay id, the state and what was asked for', async () => {
    open(sample('queued'))

    const header = await part('ReplayHeader')
    expect(within(header).getByRole('heading', { level: 1 }).textContent).toBe('20261210-094500-b7d4')
    expect(within(header).getAllByRole('heading')).toHaveLength(1)
    expect((await part('StateBadge')).textContent).toBe('Queued')
    expect(facts(header)).toEqual([
      ['Task handler', 'address-check'],
      ['Image', 'backend/task-service:main-7d3c0e5', 'sha256:c41a…2e9b'],
      ['Time range (UTC)', '8 Dec 2026, 00:00 → 9 Dec 2026, 00:00', '24 hours'],
      ['Started', 'Alex Tan', '10 Dec 2026, 09:45'],
    ])
  })

  it('shows where the page is, with a link back to Replays', async () => {
    open(sample('queued'))

    const crumbs = within(await part('ReplayHeader')).getByRole('navigation', { name: 'Breadcrumb' })
    expect(crumbs.textContent).toBe('Replays/20261210-094500-b7d4')
    expect(within(crumbs).getByRole('link', { name: 'Replays' }).getAttribute('href')).toBe('/')
  })

  it('says that it updates every 5 s while the replay waits or runs', async () => {
    for (const state of ['queued', 'pulling', 'replaying'] as const) {
      open(sample(state))
      expect((await part('ReplayHeader')).textContent).toContain('Updates every 5 s')
      cleanup()
    }
  })

  it('does not say so once the replay has failed', async () => {
    open(sample('failed'))

    const header = await part('ReplayHeader')
    expect((await part('StateBadge')).textContent).toBe('Failed')
    expect(header.textContent).not.toContain('Updates every')
    expect(components('PhaseSteps')).toHaveLength(0)
  })

  it('links to Replay again with the id of this replay', async () => {
    open(sample('replaying'))

    const again = within(await part('ReplayHeader')).getByRole('link', { name: 'Replay again' })
    expect(again.getAttribute('href')).toBe('/new?again=20261210-084000-c2f9')
  })

  it('copies the whole address of the page, says "Copied", and then reads "Copy link" again', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'], shouldAdvanceTime: true })
    const copied: string[] = []
    giveClipboard(async (text) => {
      copied.push(text)
    })
    open(sample('queued'))
    const button = within(await part('ReplayHeader')).getByRole('button', { name: 'Copy link' })

    fireEvent.click(button)

    await waitFor(() => expect(button.textContent).toBe('Copied'))
    expect(copied).toEqual([`${window.location.origin}/replays/20261210-094500-b7d4`])
    expect(copied[0]).toMatch(/^https?:\/\//)

    act(() => {
      vi.advanceTimersByTime(1600)
    })
    expect(button.textContent).toBe('Copy link')
  })

  it('does not say "Copied" when the browser copied nothing', async () => {
    // The browser of the specs has no clipboard and no older copy command.
    open(sample('queued'))
    const button = within(await part('ReplayHeader')).getByRole('button', { name: 'Copy link' })

    fireEvent.click(button)

    await waitFor(() => expect(button.textContent).toBe('Could not copy'))
  })

  it('shows the four steps, and marks the step of a waiting replay', async () => {
    open(sample('queued'))

    const row = await part('PhaseSteps')
    expect(row.getAttribute('aria-label')).toBe('Progress')
    expect(steps(row)).toEqual({
      texts: ['1Queued', '2Pulling data', '3Replaying', '4Done'],
      current: ['1Queued'],
    })
  })

  it('checks off the steps that a running replay has passed', async () => {
    open(sample('pulling'))
    expect(steps(await part('PhaseSteps'))).toEqual({
      texts: ['✓Queued', '2Pulling data', '3Replaying', '4Done'],
      current: ['2Pulling data'],
    })
    cleanup()

    open(sample('replaying'))
    expect(steps(await part('PhaseSteps'))).toEqual({
      texts: ['✓Queued', '✓Pulling data', '3Replaying', '4Done'],
      current: ['3Replaying'],
    })
  })

  it('tells a waiting replay its place in line', async () => {
    open(sample('queued'))

    const panel = await part('QueuedPanel')
    expect(within(panel).getByRole('heading', { level: 2 }).textContent).toBe('Waiting for a free worker')
    expect(panel.querySelector('p')?.textContent).toBe('Position 2 in the queue. 4 of 4 workers are busy.')
    expect(components('PullingPanel').concat(components('ReplayingPanel'), components('FailedPanel'))).toEqual([])
  })

  it('shows how many of the missing hours are pulled, and how many hours were there before', async () => {
    open(sample('pulling'))

    const panel = await part('PullingPanel')
    expect(within(panel).getByRole('heading', { level: 2 }).textContent).toBe('Pulling data')
    expect(panel.textContent).toContain('9 of 20 missing hours pulled')
    expect(panel.textContent).toContain('28 of 48 hours were already in the app.')
    expect(panel.textContent).toContain('You can close this page. The replay goes on.')
    const bar = within(panel).getByRole('progressbar', { name: 'Hours pulled' })
    expect([bar.getAttribute('aria-valuemin'), bar.getAttribute('aria-valuenow'), bar.getAttribute('aria-valuemax')]).toEqual(
      ['0', '9', '20'],
    )
    // One piece for each missing hour.
    expect(bar.children).toHaveLength(20)
  })

  it('shows the hours and the runs that are done while the replay replays', async () => {
    open(sample('replaying'))

    const panel = await part('ReplayingPanel')
    expect(within(panel).getByRole('heading', { level: 2 }).textContent).toBe('Replaying')
    expect(panel.textContent).toContain('Hours done14 / 24')
    expect(panel.textContent).toContain('Runs done71,320 / 120,000')
    const hours = within(panel).getByRole('progressbar', { name: 'Hours done' })
    expect([hours.getAttribute('aria-valuenow'), hours.getAttribute('aria-valuemax')]).toEqual(['14', '24'])
    expect(hours.children).toHaveLength(24)
    const runs = within(panel).getByRole('progressbar', { name: 'Runs done' })
    expect([runs.getAttribute('aria-valuenow'), runs.getAttribute('aria-valuemax')]).toEqual(['59', '100'])
    expect((runs.firstElementChild as HTMLElement).style.width).toBe('59%')
  })

  it('shows the four verdicts so far, each with its count and its share', async () => {
    open(sample('replaying'))

    const panel = await part('ReplayingPanel')
    const heading = within(panel).getByRole('heading', { level: 3 })
    expect(heading.textContent).toBe('Verdicts so far')
    const tiles = Array.from(heading.nextElementSibling?.children ?? []).map((tile) =>
      Array.from(tile.children).map((line) => line.textContent),
    )
    expect(tiles).toEqual([
      ['Match', '70,281', '98.54%'],
      ['Expected difference', '778', '1.09%'],
      ['Mismatch', '233', '0.33%'],
      ["Couldn't replay", '28', '0.039%'],
    ])
    // Every verdict has its icon next to its word, so that colour is not the only sign.
    expect(panel.querySelectorAll('svg')).toHaveLength(4)
    expect(panel.textContent).toContain('The verdicts of an hour show when the hour is done.')
  })

  it('shows why a replay failed, and that nothing was replayed', async () => {
    open(sample('failed'))

    const panel = await part('FailedPanel')
    expect(within(panel).getByRole('heading', { level: 2 }).textContent).toBe('The replay failed')
    expect(Array.from(panel.querySelectorAll('p')).map((line) => line.textContent)).toEqual([
      'A real client has no fake: PriceClient',
      'It stopped before the first run, so nothing was replayed. Fix the cause, then replay again.',
    ])
  })

  it('keeps the component names of the design', async () => {
    const names = ['ReplayHeader', 'StateBadge', 'PhaseSteps', 'QueuedPanel', 'PullingPanel', 'ReplayingPanel', 'FailedPanel']
    const shown = async (state: keyof typeof sampleStateIds) => {
      cleanup()
      open(sample(state))
      await part('ReplayHeader')
      return names.filter((name) => components(name).length === 1)
    }

    expect(await shown('queued')).toEqual(['ReplayHeader', 'StateBadge', 'PhaseSteps', 'QueuedPanel'])
    expect(await shown('pulling')).toEqual(['ReplayHeader', 'StateBadge', 'PhaseSteps', 'PullingPanel'])
    expect(await shown('replaying')).toEqual(['ReplayHeader', 'StateBadge', 'PhaseSteps', 'ReplayingPanel'])
    expect(await shown('failed')).toEqual(['ReplayHeader', 'StateBadge', 'FailedPanel'])
  })
})

describe('ReplayPage in other cases', () => {
  it('tells the first replay in line that it starts in seconds when the worker is free', async () => {
    open(sample('queued', { queue: { position: 1, workers: 1, busy: 0 } }))

    expect((await part('QueuedPanel')).querySelector('p')?.textContent).toBe('Next in line. It starts in a few seconds.')
  })

  it('tells a waiting replay of the demo that the one worker is busy', async () => {
    open(sample('queued', { queue: { position: 1, workers: 1, busy: 1 } }))

    expect((await part('QueuedPanel')).querySelector('p')?.textContent).toBe(
      'Position 1 in the queue. 1 of 1 worker is busy.',
    )
  })

  it('shows no bar and no count while a replay pulls and no hour was missing', async () => {
    open(withReplay(sample('pulling'), { hoursSoFar: null }))

    const panel = await part('PullingPanel')
    expect(within(panel).queryByRole('progressbar')).toBeNull()
    expect(panel.textContent).not.toContain('missing')
    expect(panel.textContent).toContain('All 48 hours were already in the app. There is nothing to pull.')
    expect(panel.textContent).toContain('You can close this page. The replay goes on.')
  })

  it('says so when no hour was in the App before the pull', async () => {
    open(withReplay(sample('pulling'), { hoursSoFar: { done: 0, of: 48 } }))

    const panel = await part('PullingPanel')
    expect(panel.textContent).toContain('0 of 48 missing hours pulled')
    expect(panel.textContent).toContain('No hour was in the app yet.')
    // A bar has 72 pieces at most, but 48 hours still get one piece each.
    expect(within(panel).getByRole('progressbar').children).toHaveLength(48)
  })

  it('starts the replay step with nothing done and no share', async () => {
    const start = sample('replaying')
    open({
      ...start,
      progress: {
        hoursTotal: 24,
        hoursPulled: 24,
        hoursReplayed: 0,
        runsToReplay: 120000,
        runsReplayed: 0,
        soFar: { runs: 0, match: 0, expected: 0, mismatch: 0, couldnt: 0 },
      },
    })

    const panel = await part('ReplayingPanel')
    expect(panel.textContent).toContain('Hours done0 / 24')
    expect(panel.textContent).toContain('Runs done0 / 120,000')
    expect(within(panel).getByRole('progressbar', { name: 'Runs done' }).getAttribute('aria-valuenow')).toBe('0')
    const tiles = within(panel).getByRole('heading', { level: 3 }).nextElementSibling
    expect(Array.from(tiles?.children ?? []).map((tile) => tile.textContent)).toEqual([
      'Match00%',
      'Expected difference00%',
      'Mismatch00%',
      "Couldn't replay00%",
    ])
  })

  it('shows the runs that are done without a total while the total is not known', async () => {
    const running = sample('replaying')
    open({ ...running, progress: running.progress === null ? null : { ...running.progress, runsToReplay: null } })

    const panel = await part('ReplayingPanel')
    expect(panel.textContent).toContain('Runs done71,320Verdicts so far')
    expect(within(panel).getByRole('progressbar', { name: 'Runs done' }).getAttribute('aria-valuenow')).toBe('0')
  })

  it('does not say that nothing was replayed when the replay stopped part way', async () => {
    open(
      withReplay(sample('failed', { failedPartWay: true }), {
        failure: 'The App stopped while this replay was running.',
      }),
    )

    expect(Array.from((await part('FailedPanel')).querySelectorAll('p')).map((line) => line.textContent)).toEqual([
      'The App stopped while this replay was running.',
      'It stopped part way, so it has no report. Fix the cause, then replay again.',
    ])
  })

  it('shows the plain report under the header once the replay is done', async () => {
    open(sampleStatus(sampleAgainId))

    const header = await part('ReplayHeader')
    expect((await part('StateBadge')).textContent).toBe('Done')
    expect(header.textContent).not.toContain('Updates every')
    expect(components('PhaseSteps')).toHaveLength(0)
    expect(screen.getByRole('heading', { level: 2 }).textContent).toBe('Report')
    const rows = within(screen.getByRole('table')).getAllByRole('row')
    expect(rows.map((row) => row.textContent)).toEqual([
      'VerdictRunsShare',
      'Match118,24098.53%',
      'Expected difference1,3101.09%',
      'Mismatch4020.34%',
      "Couldn't replay480.040%",
      'All recorded runs120,000',
    ])
  })

  it('shows a dash for a replay that has no user', async () => {
    open(withReplay(sample('queued'), { startedBy: null }))

    expect(facts(await part('ReplayHeader'))[3]).toEqual(['Started', '—', '10 Dec 2026, 09:45'])
  })

  it('says hour for a time range of one hour', async () => {
    open(withReplay(sample('queued'), { from: '2026-12-08T00:00', to: '2026-12-08T01:00', hours: 1 }))

    expect(facts(await part('ReplayHeader'))[2]).toEqual([
      'Time range (UTC)',
      '8 Dec 2026, 00:00 → 8 Dec 2026, 01:00',
      '1 hour',
    ])
  })

  it('says that it is loading until the App answers, and shows where the page is', () => {
    open(sample('queued'))

    expect(screen.getByText('Loading the replay…')).toBeTruthy()
    expect(screen.getByRole('navigation', { name: 'Breadcrumb' }).textContent).toBe('Replays/20261210-094500-b7d4')
    expect(components('ReplayHeader')).toHaveLength(0)
  })

  it('shows the message of the App for a replay that is not there, and does not ask again', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
    const fetched = stubApi({ '/api/replays/000000000000': { status: 404, message: "There is no replay '000000000000'." } })
    renderPage('000000000000')

    expect((await screen.findByRole('alert')).textContent).toBe("There is no replay '000000000000'.")
    expect(screen.getByRole('link', { name: 'Replays' }).getAttribute('href')).toBe('/')
    expect(components('ReplayHeader')).toHaveLength(0)

    act(() => {
      vi.advanceTimersByTime(60_000)
    })
    expect(fetched).toHaveBeenCalledTimes(1)
  })

  it('asks the App again every 5 s, and follows the replay to its next state', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
    const id = sampleStateIds.queued
    let answer = sample('queued')
    const fetched = stubApi({ [`/api/replays/${id}`]: () => answer })
    renderPage(id)
    await part('QueuedPanel')
    expect(fetched).toHaveBeenCalledTimes(1)

    act(() => {
      vi.advanceTimersByTime(4_900)
    })
    expect(fetched).toHaveBeenCalledTimes(1)

    // The replay left the queue: 2 of its 24 hours were in the App, and the first missing hour is pulled.
    answer = withReplay({ ...answer, queue: null }, { state: 'pulling', hoursSoFar: { done: 1, of: 22 } })
    act(() => {
      vi.advanceTimersByTime(100)
    })

    expect((await part('PullingPanel')).textContent).toContain('1 of 22 missing hours pulled')
    expect(fetched).toHaveBeenCalledTimes(2)
    expect((await part('StateBadge')).textContent).toBe('Pulling data')
    expect(components('QueuedPanel')).toHaveLength(0)
  })

  it('stops asking once the replay has failed', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
    const fetched = open(sample('failed'))
    await part('FailedPanel')

    act(() => {
      vi.advanceTimersByTime(60_000)
    })

    expect(fetched).toHaveBeenCalledTimes(1)
  })

  it('keeps what it knows when the App does not answer, says so, and goes on asking', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
    const id = sampleStateIds.replaying
    let answer: unknown = sample('replaying')
    const fetched = stubApi({ [`/api/replays/${id}`]: () => answer })
    renderPage(id)
    await part('ReplayingPanel')

    answer = { status: 503, message: 'The App is starting.' }
    act(() => {
      vi.advanceTimersByTime(5_000)
    })

    expect((await screen.findByRole('alert')).textContent).toBe('The page could not update: The App is starting.')
    expect((await part('ReplayingPanel')).textContent).toContain('Hours done14 / 24')

    // The App answers again: the line goes away, and the page shows the newer numbers.
    const running = sample('replaying')
    answer = { ...running, progress: running.progress === null ? null : { ...running.progress, hoursReplayed: 15 } }
    act(() => {
      vi.advanceTimersByTime(5_000)
    })

    await waitFor(() => expect(components('ReplayingPanel')[0].textContent).toContain('Hours done15 / 24'))
    expect(screen.queryByRole('alert')).toBeNull()
    expect(fetched).toHaveBeenCalledTimes(3)
  })
})

import { screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { renderInApp, stubApi } from '../test/render.tsx'
import { sampleReplays } from '../test/sample.ts'
import ReplaysPage from './ReplaysPage.tsx'

// The cells of one row of the table, by the id of its replay.
async function rowOf(id: string): Promise<HTMLElement[]> {
  const link = await screen.findByRole('link', { name: id })
  const row = link.closest('tr')
  if (row === null) throw new Error(`the replay ${id} is not in a row`)
  return within(row).getAllByRole('cell')
}

function components(name: string): Element[] {
  return Array.from(document.querySelectorAll(`[data-component="${name}"]`))
}

describe('ReplaysPage with the sample data of the design', () => {
  it('lists every replay in the order of the App, with the count in the title', async () => {
    stubApi({ '/api/replays': sampleReplays })
    renderInApp(<ReplaysPage />)

    const table = await screen.findByRole('table')
    const ids = within(table)
      .getAllByRole('link')
      .map((link) => link.textContent)
    expect(ids).toEqual(sampleReplays.map((replay) => replay.id))
    expect(within(components('PageHeader')[0] as HTMLElement).getByRole('heading', { level: 1 }).textContent).toBe(
      'Replays',
    )
    expect(components('PageHeader')[0].textContent).toContain('7')
  })

  it('has the columns of the design, and names the zone of the time range', async () => {
    stubApi({ '/api/replays': sampleReplays })
    renderInApp(<ReplaysPage />)

    const headers = (await screen.findAllByRole('columnheader')).map((header) => header.textContent)
    expect(headers).toEqual([
      'Replay id',
      'Task handler',
      'Image',
      'Time range (UTC)',
      'State',
      'Result in short',
      'Started by',
      'Started at',
    ])
  })

  it('shows a waiting replay with a dash for its result', async () => {
    stubApi({ '/api/replays': sampleReplays })
    renderInApp(<ReplaysPage />)

    const cells = await rowOf('20261210-094500-b7d4')
    expect(cells.map((cell) => cell.textContent)).toEqual([
      '20261210-094500-b7d4',
      'address-check',
      'main-7d3c0e5c41a…2e9b',
      '8 Dec 00:00 – 9 Dec 00:00',
      'Queued',
      '—',
      'Alex Tan',
      '10 Dec, 09:45',
    ])
    expect(within(cells[0]).getByRole('link').getAttribute('href')).toBe('/replays/20261210-094500-b7d4')
  })

  it('shows the hours so far under the state of a replay that runs', async () => {
    stubApi({ '/api/replays': sampleReplays })
    renderInApp(<ReplaysPage />)

    const pulling = await rowOf('20261210-091200-5e0a')
    expect(pulling[4].textContent).toBe('Pulling data9/20 h')
    expect(pulling[4].querySelector<HTMLElement>('[style]')?.style.width).toBe('45%')
    expect(pulling[5].textContent).toBe('—')

    const replaying = await rowOf('20261210-084000-c2f9')
    expect(replaying[4].textContent).toBe('Replaying14/24 h')
    expect(replaying[4].querySelector<HTMLElement>('[style]')?.style.width).toBe('58%')
    expect(replaying[5].textContent).toBe('—')
  })

  it('shows a failed replay with a dash for its result', async () => {
    stubApi({ '/api/replays': sampleReplays })
    renderInApp(<ReplaysPage />)

    const cells = await rowOf('20261209-161000-9d3b')
    expect(cells[4].textContent).toBe('Failed')
    expect(cells[5].textContent).toBe('—')
    expect(cells[7].textContent).toBe('9 Dec, 16:10')
  })

  it('shows the four verdict counts of a replay that is done, each with the icon of its verdict', async () => {
    stubApi({ '/api/replays': sampleReplays })
    renderInApp(<ReplaysPage />)

    const cells = await rowOf('20261202-091500-3fa2')
    expect(cells[4].textContent).toBe('Done')
    const counts = Array.from(cells[5].querySelectorAll('[data-component="VerdictCounts"] > span'))
    expect(counts.map((count) => count.textContent)).toEqual(['118,240', '1,310', '402', '48'])
    expect(within(cells[5]).getAllByRole('img').map((icon) => icon.getAttribute('aria-label'))).toEqual([
      'Match',
      'Expected difference',
      'Mismatch',
      "Couldn't replay",
    ])
  })

  it('explains the four icons under the table', async () => {
    stubApi({ '/api/replays': sampleReplays })
    const { container } = renderInApp(<ReplaysPage />)

    await screen.findByRole('table')
    const legend = container.querySelector('main > div:last-child')
    expect(Array.from(legend?.children ?? []).map((item) => item.textContent)).toEqual([
      'Match',
      'Expected difference',
      'Mismatch',
      "Couldn't replay",
    ])
  })

  it('keeps the component names of the design', async () => {
    stubApi({ '/api/replays': sampleReplays })
    renderInApp(<ReplaysPage />)

    await screen.findByRole('table')
    expect(components('PageHeader')).toHaveLength(1)
    expect(components('ReplaysTable')).toHaveLength(1)
    expect(components('StateBadge')).toHaveLength(7)
    expect(components('VerdictCounts')).toHaveLength(3)
    expect(components('EmptyState')).toHaveLength(0)
  })

  it('links to the page New replay', async () => {
    stubApi({ '/api/replays': sampleReplays })
    renderInApp(<ReplaysPage />)

    expect(screen.getByRole('link', { name: 'New replay' }).getAttribute('href')).toBe('/new')
  })
})

describe('ReplaysPage in other cases', () => {
  it('shows the empty state before the first replay, with no count and no table', async () => {
    stubApi({ '/api/replays': [] })
    renderInApp(<ReplaysPage />)

    expect((await screen.findByRole('heading', { level: 2 })).textContent).toBe('No replays yet')
    expect(components('EmptyState')[0].textContent).toContain(
      'Replay recorded runs with new code and see where the result differs.',
    )
    expect(components('PageHeader')[0].textContent).toBe('ReplaysNew replay')
    expect(screen.getAllByRole('link', { name: 'New replay' }).map((link) => link.getAttribute('href'))).toEqual([
      '/new',
      '/new',
    ])
    expect(screen.queryByRole('table')).toBeNull()
  })

  it('says that it is loading until the App answers', () => {
    stubApi({ '/api/replays': sampleReplays })
    renderInApp(<ReplaysPage />)

    expect(screen.getByText('Loading the replays…')).toBeTruthy()
    expect(screen.queryByRole('table')).toBeNull()
  })

  it('shows the message of the App when the list cannot be read', async () => {
    stubApi({ '/api/replays': { status: 500, message: 'The App failed: the database is closed' } })
    renderInApp(<ReplaysPage />)

    expect((await screen.findByRole('alert')).textContent).toBe('The App failed: the database is closed')
    expect(screen.queryByRole('table')).toBeNull()
    expect(components('EmptyState')).toHaveLength(0)
  })

  it('shows a dash for a replay that has no user, and no zone when there is no replay to take it from', async () => {
    stubApi({ '/api/replays': [{ ...sampleReplays[0], startedBy: null }] })
    renderInApp(<ReplaysPage />)

    const cells = await rowOf('20261210-094500-b7d4')
    expect(cells[6].textContent).toBe('—')
    expect(components('PageHeader')[0].textContent).toContain('1')
  })
})

import { render, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import type { ReportHour } from '../api.ts'
import { sampleDoneId, sampleReport } from '../test/sample.ts'
import ReportHours from './ReportHours.tsx'

// The 24 hours of the frame "Report, Hours".
const sample = sampleReport(sampleDoneId).hours

// The table of the frame, cell by cell: its header, its 24 hours, and all hours together.
const frame = [
  ['Hour', 'State', 'Runs', 'Not a Match', 'Sync', 'Replay', 'Raw', 'Pack', 'Peak heap'],
  ['1 Dec 00:00', 'done', '4,493', '49', '56.9 s', '1.8 min', '249.4 MB', '52.9 MB', '677 MB'],
  ['1 Dec 01:00', 'done', '5,145', '59', '62.8 s', '2.1 min', '285.6 MB', '60.6 MB', '733 MB'],
  ['1 Dec 02:00', 'done', '5,622', '65', '56.6 s', '2.0 min', '312.0 MB', '66.2 MB', '620 MB'],
  ['1 Dec 03:00', 'done', '5,797', '63', '61.1 s', '2.1 min', '321.8 MB', '68.3 MB', '678 MB'],
  ['1 Dec 04:00', 'done', '5,622', '61', '64.3 s', '2.2 min', '312.0 MB', '66.2 MB', '732 MB'],
  ['1 Dec 05:00', 'done', '5,145', '63', '55.0 s', '1.9 min', '285.6 MB', '60.6 MB', '619 MB'],
  ['1 Dec 06:00', 'done', '4,493', '49', '57.0 s', '1.8 min', '249.4 MB', '52.9 MB', '679 MB'],
  ['1 Dec 07:00', 'done', '3,841', '42', '58.6 s', '1.8 min', '213.2 MB', '45.2 MB', '731 MB'],
  ['1 Dec 08:00', 'done', '3,363', '49', '49.3 s', '1.5 min', '186.7 MB', '39.6 MB', '619 MB'],
  ['1 Dec 09:00', 'done', '3,188', '45', '52.9 s', '1.6 min', '176.9 MB', '37.5 MB', '680 MB'],
  ['1 Dec 10:00', 'done', '5,392', '73', '63.5 s', '2.1 min', '299.3 MB', '63.5 MB', '731 MB'],
  ['1 Dec 11:00', 'done', '5,870', '113', '57.3 s', '2.0 min', '325.8 MB', '69.1 MB', '618 MB'],
  ['1 Dec 12:00', 'done', '6,522', '121', '63.7 s', '2.2 min', '362.0 MB', '76.8 MB', '681 MB'],
  ['1 Dec 13:00', 'done', '7,174', '179', '69.2 s', '2.5 min', '398.2 MB', '84.5 MB', '730 MB'],
  ['1 Dec 14:00', 'done', '7,651', '192', '62.9 s', '2.3 min', '424.7 MB', '90.1 MB', '618 MB'],
  ['1 Dec 15:00', 'done', '7,826', '116', '67.9 s', '2.5 min', '434.4 MB', '92.2 MB', '682 MB'],
  ['1 Dec 16:00', 'done', '5,622', '76', '64.2 s', '2.2 min', '312.0 MB', '66.2 MB', '730 MB'],
  ['1 Dec 17:00', 'done', '5,145', '76', '54.9 s', '1.9 min', '285.6 MB', '60.6 MB', '617 MB'],
  ['1 Dec 18:00', 'done', '4,493', '61', '57.3 s', '1.9 min', '249.4 MB', '52.9 MB', '683 MB'],
  ['1 Dec 19:00', 'done', '3,841', '52', '58.4 s', '1.8 min', '213.2 MB', '45.2 MB', '729 MB'],
  ['1 Dec 20:00', 'done', '3,363', '40', '49.1 s', '1.5 min', '186.7 MB', '39.6 MB', '617 MB'],
  ['1 Dec 21:00', 'done', '3,188', '37', '53.2 s', '1.6 min', '176.9 MB', '37.5 MB', '684 MB'],
  ['1 Dec 22:00', 'done', '3,363', '37', '56.9 s', '1.7 min', '186.7 MB', '39.6 MB', '728 MB'],
  ['1 Dec 23:00', 'done', '3,841', '42', '50.6 s', '1.6 min', '213.2 MB', '45.2 MB', '616 MB'],
  ['24 hours', 'all done', '120,000', '1,760', '23.4 min', '46.6 min', '6,660.7 MB', '1,413.0 MB', '733 MB'],
]

function hour(changed: Partial<ReportHour>): ReportHour {
  return { ...sample[0], ...changed }
}

// The table as the texts of its cells, row by row.
function cells(): (string | null)[][] {
  return screen.getAllByRole('row').map((row) => Array.from(row.children).map((cell) => cell.textContent))
}

describe('The tab Hours', () => {
  it('shows the 24 hours of the frame cell by cell, and all hours together in the last row', () => {
    render(<ReportHours hours={sample} zone="UTC" />)

    // The App names the zone of the hours in the header. The frame does not.
    expect(cells()).toEqual([['Hour (UTC)', ...frame[0].slice(1)], ...frame.slice(1)])
    expect(document.querySelectorAll('[data-component="HoursTable"]')).toHaveLength(1)
  })

  it('says above the table what an hour is', () => {
    render(<ReportHours hours={sample} zone="UTC" />)

    expect(
      screen.getByText('One hour is the unit of work: it is pulled, replayed, resumed and cleaned on its own.'),
    ).toBeTruthy()
  })

  it('names the zone of the replay at the hours', () => {
    render(<ReportHours hours={sample} zone="Asia/Bangkok" />)

    expect(screen.getAllByRole('columnheader')[0].textContent).toBe('Hour (Asia/Bangkok)')
  })

  it('lets a long name of a zone go on in the next line after a slash, so that it does not widen the column', () => {
    render(<ReportHours hours={sample} zone="America/Argentina/ComodRivadavia" />)

    const header = screen.getAllByRole('columnheader')[0]
    expect(header.textContent).toBe('Hour (America/Argentina/ComodRivadavia)')
    expect(header.querySelector('span')?.innerHTML).toBe('America/<wbr>Argentina/<wbr>ComodRivadavia')
  })

  it('makes the nine titles the headers of their columns, and an hour the header of its row', () => {
    render(<ReportHours hours={sample} zone="UTC" />)

    expect(screen.getAllByRole('columnheader')).toHaveLength(9)
    const rowHeaders = screen.getAllByRole('rowheader').map((header) => header.textContent)
    expect(rowHeaders).toHaveLength(25)
    expect(rowHeaders[0]).toBe('1 Dec 00:00')
    expect(rowHeaders[23]).toBe('1 Dec 23:00')
    expect(rowHeaders[24]).toBe('24 hours')
  })

  it('says that an hour failed and why, in a row of its own under the numbers of that hour', () => {
    const hours = [sample[0], hour({ hour: '2026120101', done: false, failure: 'the worker ran out of memory' }), sample[2]]
    render(<ReportHours hours={hours} zone="UTC" />)

    const rows = cells()
    expect(rows).toHaveLength(6)
    expect(rows[2].slice(0, 3)).toEqual(['1 Dec 01:00', 'failed', '4,493'])
    expect(rows[3]).toEqual(['', 'Reason: the worker ran out of memory'])
    // The reason has the room of all columns after the hour.
    expect(screen.getAllByRole('row')[3].querySelectorAll('td')[1].colSpan).toBe(8)
    expect(rows[4][0]).toBe('1 Dec 02:00')
    // The word "failed" has an icon, so that colour is not the only sign.
    const failed = within(screen.getAllByRole('row')[2]).getByText('failed')
    expect(failed.querySelectorAll('svg[aria-hidden="true"]')).toHaveLength(1)
    expect(within(screen.getAllByRole('row')[1]).getByText('done').querySelector('svg')).toBeNull()
  })

  it('counts the hours that failed in the last row', () => {
    const failed = (key: string) => hour({ hour: key, done: false, failure: null })
    render(<ReportHours hours={[sample[0], failed('2026120101'), failed('2026120102')]} zone="UTC" />)

    const rows = cells()
    expect(rows.at(-1)?.slice(0, 3)).toEqual(['3 hours', '2 failed', '13,479'])
    expect(rows[3]).toEqual(['', 'Reason: no reason recorded'])
  })

  it('writes a dash for a time, a size or a heap that an hour does not have', () => {
    const empty = hour({ hour: '2026120101', syncMs: 0, replayMs: 0, rawBytes: 0, packBytes: 0, peakHeapMb: 0 })
    render(<ReportHours hours={[empty]} zone="UTC" />)

    expect(cells()[1]).toEqual(['1 Dec 01:00', 'done', '4,493', '49', '—', '—', '—', '—', '—'])
    expect(cells()[2]).toEqual(['1 hour', 'all done', '4,493', '49', '—', '—', '—', '—', '—'])
  })

  it('names each hour with its day, so that the hours of two days differ', () => {
    render(<ReportHours hours={[hour({ hour: '2026113023' }), hour({ hour: '2026120100' })]} zone="UTC" />)

    expect(screen.getAllByRole('rowheader').map((header) => header.textContent)).toEqual([
      '30 Nov 23:00',
      '1 Dec 00:00',
      '2 hours',
    ])
  })
})

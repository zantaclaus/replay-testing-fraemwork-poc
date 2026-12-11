import { render, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import type { Rule } from '../api.ts'
import { sampleDoneId, sampleReport } from '../test/sample.ts'
import ReportRules from './ReportRules.tsx'

// The three rules of the frame "Report, Rules".
const sample = sampleReport(sampleDoneId).rules

function rule(changed: Partial<Rule>): Rule {
  return { ...sample[0], ...changed }
}

// The table as the texts of its cells, row by row.
function cells(): (string | null)[][] {
  return screen.getAllByRole('row').map((row) => Array.from(row.children).map((cell) => cell.textContent))
}

describe('The tab Rules', () => {
  it('shows the three rules of the frame in its table', () => {
    render(<ReportRules rules={sample} />)

    expect(cells()).toEqual([
      ['Rule', 'Kind', 'Status', 'Pattern', 'Reason', 'Runs hit'],
      ['ignore-priced-at', 'ignore', 'approved', 'state:/lines/*/pricedAt', 'The new path writes the time of the replay', '1,310'],
      ['mask-trace-id', 'masked value', 'approved', 'call:price.quote:request/traceId', 'A new id for every call', 'never used'],
      ['expected-rounding', 'expected difference', 'proposed', 'state:/lines/*/total', 'The new path rounds half up', 'would cover 28'],
    ])
    expect(document.querySelectorAll('[data-component="RulesTable"]')).toHaveLength(1)
  })

  it('says above the table what a rule is, and which rule is a candidate to delete', () => {
    render(<ReportRules rules={sample} />)

    expect(
      screen.getByText('What the comparison accepts. An approved rule that was never used is a candidate to delete.'),
    ).toBeTruthy()
  })

  it('makes the six titles the headers of their columns, and the id of a rule the header of its row', () => {
    render(<ReportRules rules={sample} />)

    expect(screen.getAllByRole('columnheader').map((header) => header.textContent)).toEqual([
      'Rule',
      'Kind',
      'Status',
      'Pattern',
      'Reason',
      'Runs hit',
    ])
    expect(screen.getAllByRole('rowheader').map((header) => header.textContent)).toEqual([
      'ignore-priced-at',
      'mask-trace-id',
      'expected-rounding',
    ])
  })

  it('gives an approved rule a check mark, so that colour is not the only sign of its status', () => {
    render(<ReportRules rules={sample} />)

    const [, approved, , proposed] = screen.getAllByRole('row')
    expect(within(approved).getByText('approved').querySelectorAll('svg[aria-hidden="true"]')).toHaveLength(1)
    expect(within(proposed).getByText('proposed').querySelector('svg')).toBeNull()
  })

  it('keeps a pattern of up to 36 characters in one piece, as the frame shows the three patterns', () => {
    const fits = 'state:/lines/*/delivery/address/town'
    render(<ReportRules rules={[...sample, rule({ id: 'fits', pattern: fits })]} />)

    const patterns = screen.getAllByRole('row').slice(1).map((row) => row.children[3])
    expect(fits).toHaveLength(36)
    expect(patterns.map((pattern) => pattern.querySelector('span')?.innerHTML)).toEqual([
      'state:/lines/*/pricedAt',
      'call:price.quote:request/traceId',
      'state:/lines/*/total',
      fits,
    ])
  })

  it('lets a longer pattern go on in the next line after a slash or a colon, not in the middle of a name', () => {
    const long = 'call:delivery.check:request/address/code'
    render(<ReportRules rules={[rule({ pattern: long }), rule({ id: 'longer', pattern: 'state:/lines/*/delivery/address/towns' })]} />)

    const patterns = screen.getAllByRole('row').slice(1).map((row) => row.children[3])
    expect(patterns[0].textContent).toBe(long)
    expect(patterns[0].querySelector('span')?.innerHTML).toBe('call:<wbr>delivery.check:<wbr>request/<wbr>address/<wbr>code')
    expect(patterns[1].querySelector('span')?.innerHTML).toBe('state:<wbr>/<wbr>lines/<wbr>*/<wbr>delivery/<wbr>address/<wbr>towns')
  })

  it('lets a link in a reason go on in the next line after a slash', () => {
    render(<ReportRules rules={[rule({ reason: 'See tracker.example/browse/PRICE-12 for the decision' })]} />)

    const reason = screen.getAllByRole('row')[1].children[4]
    expect(reason.textContent).toBe('See tracker.example/browse/PRICE-12 for the decision')
    expect(reason.querySelector('span')?.innerHTML).toBe('See tracker.example/<wbr>browse/<wbr>PRICE-12 for the decision')
  })

  it('says that the replay has no rule, in place of the table', () => {
    render(<ReportRules rules={[]} />)

    expect(screen.getByText('This replay has no rule. Every difference is a Mismatch.')).toBeTruthy()
    expect(screen.queryByRole('table')).toBeNull()
    expect(screen.getByText(/^What the comparison accepts\./)).toBeTruthy()
  })

  it('shows a kind and a status that it does not know as they are, with what the rule would cover', () => {
    render(<ReportRules rules={[rule({ id: 'swap-currency', kind: 'rewrite', status: 'draft', hits: 4, proposedHits: 3 })]} />)

    expect(cells()[1]).toEqual([
      'swap-currency',
      'rewrite',
      'draft',
      'state:/lines/*/pricedAt',
      'The new path writes the time of the replay',
      'would cover 3',
    ])
  })

  it('shows every rule of a long list, in the order of the report', () => {
    const many = Array.from({ length: 40 }, (_, index) => rule({ id: `rule-${index + 1}`, hits: index }))
    render(<ReportRules rules={many} />)

    const ids = screen.getAllByRole('rowheader').map((header) => header.textContent)
    expect(ids).toHaveLength(40)
    expect(ids.slice(0, 2)).toEqual(['rule-1', 'rule-2'])
    expect(ids.at(-1)).toBe('rule-40')
    // The first rule of this list has no hit: it is approved, so it was never used.
    expect(cells()[1].at(-1)).toBe('never used')
    expect(cells()[40].at(-1)).toBe('39')
  })
})

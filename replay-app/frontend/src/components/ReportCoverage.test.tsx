import { fireEvent, render, screen, within } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import type { Coverage, Gap, SourceFile } from '../api.ts'
import { sampleDoneId, sampleReport } from '../test/sample.ts'
import ReportCoverage from './ReportCoverage.tsx'

// The coverage of the frame "Report, Coverage": one file of 106 lines, 15 of them with code, and two gaps.
const sample = sampleReport(sampleDoneId).coverage

function withCoverage(changed: Partial<Coverage>): Coverage {
  return { ...sample, ...changed }
}

function file(path: string, covered: number[], partlyRun: number[], neverRun: number[], lines = 0): SourceFile {
  return { path, covered, partlyRun, neverRun, source: Array.from({ length: lines }, (_, index) => `// line ${index + 1}`) }
}

function gap(className: string, sourceFile: string, line: number, kind = 'never run'): Gap {
  return { className, sourceFile, line, kind }
}

// Three files: one with three gaps, one with one gap, one with none. All of it is made up.
// The report holds the text of the first and of the last, and not of the one in the middle.
const three = withCoverage({
  verdict: 'not covered',
  why: ['4 lines were never or only partly run'],
  classes: 4,
  lines: 11,
  coveredLines: 7,
  gapCount: 4,
  files: [
    file('shop/order/Mapper.scala', [3, 4], [9], []),
    file('shop/order/Handler.scala', [10, 11, 12], [20], [30, 31], 40),
    file('shop/Wiring.scala', [5, 6], [], [], 8),
  ],
  gaps: [
    gap('shop.order.Mapper', 'Mapper.scala', 9, 'partly run'),
    gap('shop.order.Handler', 'Handler.scala', 31),
    gap('shop.order.Handler$', 'Handler.scala', 20, 'partly run'),
    gap('shop.order.Handler', 'Handler.scala', 30),
  ],
})

function part(name: string): HTMLElement {
  const found = document.querySelectorAll<HTMLElement>(`[data-component="${name}"]`)
  if (found.length !== 1) throw new Error(`the page has ${found.length} parts named ${name}`)
  return found[0]
}

function texts(elements: Iterable<Element>): (string | null)[] {
  return Array.from(elements).map((element) => element.textContent)
}

// The options of the list of files and of the list of gaps.
function files(): HTMLElement[] {
  return within(part('FileList')).queryAllByRole('option')
}

function gaps(): HTMLElement[] {
  return within(part('GapList')).queryAllByRole('option')
}

// The texts of the options that say that they are picked.
function picked(options: HTMLElement[]): (string | null)[] {
  return texts(options.filter((option) => option.getAttribute('aria-selected') === 'true'))
}

// The window on the lines of the open file, and its lines.
function source(): HTMLElement {
  return within(part('SourceView')).getByRole('group')
}

function lines(): Element[] {
  return Array.from(source().firstElementChild?.children ?? [])
}

// The line that the view marks as the line of the picked gap: its number.
function currentLine(): string | null | undefined {
  const marked = lines().filter((line) => line.getAttribute('aria-current') === 'true')
  if (marked.length > 1) throw new Error(`${marked.length} lines are marked`)
  return marked[0]?.firstElementChild?.textContent
}

function openPath(): string | null {
  return within(part('SourceView')).getByRole('heading').textContent
}

function button(name: string): HTMLButtonElement {
  return within(part('SourceView')).getByRole('button', { name })
}

// The browser of the specs lays nothing out, so it gives a view no height. This gives the view of the source
// the 720px that it has in the design: 30 lines of 24px.
function giveViewHeight(height: number) {
  vi.spyOn(Element.prototype, 'clientHeight', 'get').mockImplementation(function (this: Element) {
    return this.getAttribute('role') === 'group' ? height : 0
  })
}

describe('The tab Coverage with the sample data of the design', () => {
  it('shows the coverage in numbers, and the verdict of the framework with its reason', () => {
    render(<ReportCoverage coverage={sample} />)

    const summary = part('CoverageSummary')
    expect(texts(summary.querySelectorAll(':scope > div:first-child > div'))).toEqual([
      '86.67%',
      'lines fully run · 13 of 15 lines with code',
    ])
    expect(texts(summary.querySelectorAll(':scope > div:nth-child(2) > div'))).toEqual([
      '1partly run',
      '1never run',
      '1source file, 3 classes',
    ])
    expect(summary.querySelector(':scope > div:last-child')?.textContent).toBe(
      'No verdict. The window is 1 full day. At least 3 are needed.',
    )
    // The verdict has an icon, so that colour is not the only sign.
    expect(summary.querySelectorAll(':scope > div:last-child > svg[aria-hidden="true"]')).toHaveLength(1)
  })

  it('lists the one source file, with its package and the share of its lines that were fully run', () => {
    render(<ReportCoverage coverage={sample} />)

    expect(within(part('FileList')).getByRole('listbox', { name: 'Source files' })).toBeTruthy()
    expect(texts(files())).toEqual(['PricingAgent.scala86% of its lines fully runreplay/fixture'])
    expect(picked(files())).toHaveLength(1)
    // The bar of the file has a piece for each kind of line: 13 covered, 1 partly run, 1 never run.
    const pieces = Array.from(files()[0].querySelectorAll<HTMLElement>('[aria-hidden="true"] > span'))
    expect(pieces.map((piece) => piece.style.flexGrow)).toEqual(['13', '1', '1'])
  })

  it('lists the two gaps, each with its file and line, its kind and its class', () => {
    render(<ReportCoverage coverage={sample} />)

    expect(within(part('GapList')).getByRole('heading', { name: 'Gaps 2' })).toBeTruthy()
    expect(within(part('GapList')).getByRole('listbox', { name: 'Gaps 2' })).toBeTruthy()
    expect(gaps().map((one) => texts(one.querySelectorAll(':scope > span:first-child > span, :scope > span:last-child')))).toEqual([
      ['', 'PricingAgent.scala:84', 'never run', 'replay.fixture.PricingHandler'],
      ['', 'PricingAgent.scala:94', 'partly run', 'replay.fixture.PricingOutputMapper'],
    ])
  })

  it('opens on the first gap: its file, with the line of the gap marked', () => {
    render(<ReportCoverage coverage={sample} />)

    expect(openPath()).toBe('replay/fixture/PricingAgent.scala')
    expect(picked(gaps())).toEqual(['PricingAgent.scala:84never runreplay.fixture.PricingHandler'])
    expect(currentLine()).toBe('84')
    expect(source().getAttribute('aria-label')).toBe('Source of replay/fixture/PricingAgent.scala')
  })

  it('shows every line of the file with its number, and a sign on each line that holds code', () => {
    render(<ReportCoverage coverage={sample} />)

    const shown = lines()
    expect(shown).toHaveLength(106)
    expect(texts(shown[0].children)).toEqual(['1', '', 'package replay.fixture'])
    expect(texts(shown[72].children)).toEqual([
      '73',
      '✓',
      '  override def handle(input: PricingInput): Future[(TaskOutcome, Option[PricingOutput])] =',
    ])
    expect(texts(shown[83].children)).toEqual([
      '84',
      '✗',
      '      case Left(_) => PricedLine(workItemId = line.workItemId, total = None, status = OrderLine.Rejected)',
    ])
    expect(shown[93].children[1].textContent).toBe('~')
    expect(texts(shown[97].children)).toEqual(['98', '', ''])
  })

  it('says the sign of a line in words for a screen reader, and says nothing for a line with no code', () => {
    render(<ReportCoverage coverage={sample} />)

    const signs = within(source()).getAllByRole('img')
    expect(signs).toHaveLength(15)
    expect(signs.filter((sign) => sign.getAttribute('aria-label') === 'covered')).toHaveLength(13)
    expect(lines()[83].children[1].getAttribute('aria-label')).toBe('never run')
    expect(lines()[93].children[1].getAttribute('aria-label')).toBe('partly run')
    expect(lines()[0].children[1].hasAttribute('role')).toBe(false)
  })

  it('counts the lines of each sign above the source, and says what no sign means', () => {
    render(<ReportCoverage coverage={sample} />)

    const legend = part('SourceView').children[1]
    expect(texts(legend.children)).toEqual([
      '✓ 13 covered',
      '~ 1 partly run',
      '✗ 1 never run',
      'No mark: no code of the scope on this line',
    ])
  })

  it('scrolls the source so that the lines 69 to 98 of the frame show around the gap', () => {
    giveViewHeight(720)
    render(<ReportCoverage coverage={sample} />)

    // 68 lines of 24px are above line 69.
    expect(source().scrollTop).toBe(68 * 24)
  })

  it('goes to the next gap and back with the two buttons, around the ends of the list', () => {
    render(<ReportCoverage coverage={sample} />)

    fireEvent.click(button('Next gap'))
    expect(currentLine()).toBe('94')
    expect(picked(gaps())).toEqual(['PricingAgent.scala:94partly runreplay.fixture.PricingOutputMapper'])

    fireEvent.click(button('Next gap'))
    expect(currentLine()).toBe('84')

    fireEvent.click(button('Previous gap'))
    expect(currentLine()).toBe('94')

    fireEvent.click(button('Previous gap'))
    expect(currentLine()).toBe('84')
  })

  it('scrolls to the gap again on a step, after the reader scrolled away', () => {
    giveViewHeight(720)
    render(<ReportCoverage coverage={withCoverage({ gaps: [sample.gaps[0]], gapCount: 1 })} />)
    source().scrollTop = 0
    source().scrollLeft = 300

    fireEvent.click(button('Next gap'))

    expect(currentLine()).toBe('84')
    expect(source().scrollTop).toBe(68 * 24)
    expect(source().scrollLeft).toBe(0)
  })

  it('opens a gap on a click on it', () => {
    giveViewHeight(720)
    render(<ReportCoverage coverage={sample} />)

    fireEvent.click(gaps()[1])

    expect(picked(gaps())).toEqual(['PricingAgent.scala:94partly runreplay.fixture.PricingOutputMapper'])
    expect(currentLine()).toBe('94')
    // Line 94 goes to the middle of the view: 78 lines are above the first line that shows.
    expect(source().scrollTop).toBe(78 * 24)
  })

  it('lets the Tab key reach one file, one gap, the two buttons and the source', () => {
    render(<ReportCoverage coverage={sample} />)

    expect(files().map((option) => option.tabIndex)).toEqual([0])
    expect(gaps().map((option) => option.tabIndex)).toEqual([0, -1])
    expect(source().tabIndex).toBe(0)

    fireEvent.click(button('Next gap'))
    expect(gaps().map((option) => option.tabIndex)).toEqual([-1, 0])
  })

  it('moves through the gaps with the arrow keys, Home and End, and takes the focus along', () => {
    render(<ReportCoverage coverage={sample} />)
    gaps()[0].focus()

    fireEvent.keyDown(gaps()[0], { key: 'ArrowDown' })
    expect(currentLine()).toBe('94')
    expect(document.activeElement).toBe(gaps()[1])

    // The list ends here. The key does not go around.
    fireEvent.keyDown(gaps()[1], { key: 'ArrowDown' })
    expect(currentLine()).toBe('94')

    fireEvent.keyDown(gaps()[1], { key: 'Home' })
    expect(currentLine()).toBe('84')
    expect(document.activeElement).toBe(gaps()[0])

    fireEvent.keyDown(gaps()[0], { key: 'End' })
    expect(currentLine()).toBe('94')
    expect(document.activeElement).toBe(gaps()[1])

    fireEvent.keyDown(gaps()[1], { key: 'ArrowUp' })
    expect(currentLine()).toBe('84')
  })

  it('keeps the page where it is when an arrow key moves in a list, and leaves every other key alone', () => {
    render(<ReportCoverage coverage={sample} />)

    // fireEvent says false when the page stopped what the browser would do with the key: scroll the page.
    expect(fireEvent.keyDown(gaps()[0], { key: 'ArrowDown' })).toBe(false)
    expect(fireEvent.keyDown(gaps()[1], { key: 'Tab' })).toBe(true)
    expect(fireEvent.keyDown(gaps()[1], { key: 'a' })).toBe(true)
    expect(currentLine()).toBe('94')
  })

  it('says so when no file matches the search, and keeps the open file open', () => {
    render(<ReportCoverage coverage={sample} />)
    const search = screen.getByRole('searchbox', { name: 'Filter by file or package' })
    expect(search.getAttribute('placeholder')).toBe('Filter by file or package')

    fireEvent.change(search, { target: { value: 'billing' } })
    expect(within(part('FileList')).getByText('No file matches.')).toBeTruthy()
    expect(files()).toHaveLength(0)
    expect(openPath()).toBe('replay/fixture/PricingAgent.scala')
    expect(currentLine()).toBe('84')

    fireEvent.change(search, { target: { value: 'replay.fixture' } })
    expect(files()).toHaveLength(1)
  })

  it('keeps the one file when only the files with a gap are asked for', () => {
    render(<ReportCoverage coverage={sample} />)
    const only = screen.getByRole<HTMLInputElement>('checkbox', { name: 'Only files with a gap' })
    expect(only.checked).toBe(false)

    fireEvent.click(only)

    expect(only.checked).toBe(true)
    expect(files()).toHaveLength(1)
  })

  it('keeps the component names of the design', () => {
    render(<ReportCoverage coverage={sample} />)

    for (const name of ['CoverageSummary', 'FileList', 'GapList', 'SourceView']) expect(part(name)).toBeTruthy()
  })
})

describe('The tab Coverage in other cases', () => {
  it('lists the files with the most gaps first, and the gaps file after file and down each file', () => {
    render(<ReportCoverage coverage={three} />)

    expect(files().map((option) => option.querySelector('span')?.textContent)).toEqual([
      'Handler.scala',
      'Mapper.scala',
      'Wiring.scala',
    ])
    expect(gaps().map((option) => option.querySelector(':scope > span:first-child')?.textContent)).toEqual([
      'Handler.scala:20partly run',
      'Handler.scala:30never run',
      'Handler.scala:31never run',
      'Mapper.scala:9partly run',
    ])
    expect(within(part('GapList')).getByRole('heading', { name: 'Gaps 4' })).toBeTruthy()
  })

  it('opens on the first gap of the file with the most gaps', () => {
    render(<ReportCoverage coverage={three} />)

    expect(openPath()).toBe('shop/order/Handler.scala')
    expect(picked(files())).toEqual(['Handler.scala50% of its lines fully runshop/order'])
    expect(currentLine()).toBe('20')
    expect(lines()).toHaveLength(40)
  })

  it('shows the numbers and a bad verdict of a report with more than one file', () => {
    render(<ReportCoverage coverage={three} />)

    const summary = part('CoverageSummary')
    expect(texts(summary.querySelectorAll(':scope > div:nth-child(-n+2) > div'))).toEqual([
      '63.64%',
      'lines fully run · 7 of 11 lines with code',
      '2partly run',
      '2never run',
      '3source files, 4 classes',
    ])
    expect(summary.querySelector(':scope > div:last-child')?.textContent).toBe(
      'Not covered. 4 lines were never or only partly run.',
    )
  })

  it('shows a good verdict, and says what it means', () => {
    const covered = withCoverage({
      verdict: 'covered',
      why: [],
      lines: 2,
      coveredLines: 2,
      gapCount: 0,
      gaps: [],
      files: [file('shop/Wiring.scala', [5, 6], [], [], 8)],
    })
    render(<ReportCoverage coverage={covered} />)

    expect(part('CoverageSummary').querySelector(':scope > div:last-child')?.textContent).toBe(
      'Covered. Every line with code was fully run.',
    )
    expect(within(part('GapList')).getByRole('heading', { name: 'Gaps 0' })).toBeTruthy()
    expect(within(part('GapList')).getByText('Every line with code was fully run.')).toBeTruthy()
    expect(gaps()).toHaveLength(0)
  })

  it('counts the lines that were partly run apart from the lines that were never run', () => {
    const coverage = withCoverage({ files: [file('shop/Wiring.scala', [1], [2, 3, 4], [5], 8)], gaps: [], gapCount: 4 })
    render(<ReportCoverage coverage={coverage} />)

    expect(texts(part('CoverageSummary').querySelectorAll(':scope > div:nth-child(2) > div')).slice(0, 2)).toEqual([
      '3partly run',
      '1never run',
    ])
  })

  it('gives each kind of verdict its own icon, so that colour is not the only sign', () => {
    const icons = ['covered', 'not covered', 'no verdict'].map((verdict) => {
      const { unmount } = render(<ReportCoverage coverage={withCoverage({ verdict })} />)
      const icon = part('CoverageSummary').querySelector(':scope > div:last-child > svg')?.innerHTML
      unmount()
      return icon
    })

    expect(icons.every((icon) => icon !== undefined && icon !== '')).toBe(true)
    expect(new Set(icons).size).toBe(3)
  })

  it('shows a verdict that it does not know as it is, with no reason when the report gives none', () => {
    render(<ReportCoverage coverage={withCoverage({ verdict: 'unsure', why: [] })} />)

    expect(part('CoverageSummary').querySelector(':scope > div:last-child')?.textContent).toBe('Unsure.')
  })

  it('says so when the report counts gaps and lists none of them', () => {
    render(<ReportCoverage coverage={withCoverage({ gaps: [], gapCount: 5 })} />)

    expect(within(part('GapList')).getByRole('heading', { name: 'Gaps 5' })).toBeTruthy()
    expect(within(part('GapList')).getByText('The report lists no gap.')).toBeTruthy()
    expect(
      within(part('GapList')).getByText('The list holds 0 of the 5 gaps. The source of a file marks every gap of the file.'),
    ).toBeTruthy()
    // The file still opens, at its top.
    expect(openPath()).toBe('replay/fixture/PricingAgent.scala')
    expect(currentLine()).toBeUndefined()
  })

  it('scrolls the list of gaps so that the picked gap shows, when a button picks it', () => {
    // The browser of the specs lays nothing out. This gives the list a height of 100px, and each gap 50px
    // with 4px between two gaps, after the 3px of room at the top of the list.
    vi.spyOn(Element.prototype, 'clientHeight', 'get').mockImplementation(function (this: Element) {
      return this.getAttribute('role') === 'listbox' ? 100 : 0
    })
    vi.spyOn(HTMLElement.prototype, 'offsetHeight', 'get').mockImplementation(function (this: HTMLElement) {
      return this.getAttribute('role') === 'option' ? 50 : 0
    })
    vi.spyOn(HTMLElement.prototype, 'offsetTop', 'get').mockImplementation(function (this: HTMLElement) {
      const options = Array.from(this.parentElement?.children ?? [])
      return this.getAttribute('role') === 'option' ? 3 + options.indexOf(this) * 54 : 0
    })
    render(<ReportCoverage coverage={three} />)
    const list = within(part('GapList')).getByRole('listbox')
    expect(list.scrollTop).toBe(0)

    // The second gap ends at 107px: 3px of room under it make 110px, and the list shows 100px.
    fireEvent.click(button('Next gap'))
    expect(list.scrollTop).toBe(10)

    fireEvent.click(button('Next gap'))
    expect(list.scrollTop).toBe(64)

    // Back at the first gap, the list is at its top again.
    fireEvent.click(button('Previous gap'))
    fireEvent.click(button('Previous gap'))
    expect(list.scrollTop).toBe(0)
  })

  it('opens the first file at its top when the report has no gap, and switches the two buttons off', () => {
    giveViewHeight(720)
    const covered = withCoverage({ verdict: 'covered', why: [], gapCount: 0, gaps: [], files: [file('shop/Wiring.scala', [5, 6], [], [], 80)] })
    render(<ReportCoverage coverage={covered} />)

    expect(openPath()).toBe('shop/Wiring.scala')
    expect(currentLine()).toBeUndefined()
    expect(source().scrollTop).toBe(0)
    expect(button('Previous gap').disabled).toBe(true)
    expect(button('Next gap').disabled).toBe(true)
  })

  it('steps from the last gap of a file into the next file, and back', () => {
    render(<ReportCoverage coverage={three} />)

    fireEvent.click(button('Next gap'))
    fireEvent.click(button('Next gap'))
    expect([openPath(), currentLine()]).toEqual(['shop/order/Handler.scala', '31'])

    fireEvent.click(button('Next gap'))
    expect(openPath()).toBe('shop/order/Mapper.scala')
    expect(picked(files())).toEqual(['Mapper.scala66% of its lines fully runshop/order'])
    expect(picked(gaps())).toEqual(['Mapper.scala:9partly runshop.order.Mapper'])

    fireEvent.click(button('Previous gap'))
    expect([openPath(), currentLine()]).toEqual(['shop/order/Handler.scala', '31'])
  })

  it('opens a file on a click: at its first gap, or at its top when it has none', () => {
    giveViewHeight(720)
    render(<ReportCoverage coverage={three} />)

    fireEvent.click(files()[2])
    expect(openPath()).toBe('shop/Wiring.scala')
    expect(picked(files())).toEqual(['Wiring.scala100% of its lines fully runshop'])
    expect(picked(gaps())).toEqual([])
    expect(currentLine()).toBeUndefined()
    expect(source().scrollTop).toBe(0)
    expect(lines()).toHaveLength(8)

    fireEvent.click(files()[0])
    expect([openPath(), currentLine()]).toEqual(['shop/order/Handler.scala', '20'])
    expect(picked(gaps())).toEqual(['Handler.scala:20partly runshop.order.Handler$'])
  })

  it('keeps the picked gap on a click on the file that is open already', () => {
    render(<ReportCoverage coverage={three} />)
    fireEvent.click(gaps()[2])
    expect(currentLine()).toBe('31')

    fireEvent.click(files()[0])

    expect(currentLine()).toBe('31')
  })

  it('steps to the first gap from a file that has none', () => {
    render(<ReportCoverage coverage={three} />)
    fireEvent.click(files()[2])

    fireEvent.click(button('Next gap'))
    expect([openPath(), currentLine()]).toEqual(['shop/order/Handler.scala', '20'])

    fireEvent.click(files()[2])
    fireEvent.click(button('Previous gap'))
    expect(openPath()).toBe('shop/order/Mapper.scala')
  })

  it('moves through the files with the arrow keys, and opens the file that it reaches', () => {
    render(<ReportCoverage coverage={three} />)
    files()[0].focus()

    fireEvent.keyDown(files()[0], { key: 'ArrowDown' })
    expect(openPath()).toBe('shop/order/Mapper.scala')
    expect(document.activeElement).toBe(files()[1])
    expect(files().map((option) => option.tabIndex)).toEqual([-1, 0, -1])

    fireEvent.keyDown(files()[1], { key: 'End' })
    expect(openPath()).toBe('shop/Wiring.scala')
    expect(document.activeElement).toBe(files()[2])
  })

  it('opens the option that has the focus on Enter and on the space bar', () => {
    render(<ReportCoverage coverage={three} />)
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'wiring' } })
    // The open file is not in the list now. The Tab key reaches the first file that is.
    expect(files().map((option) => option.tabIndex)).toEqual([0])
    expect(picked(files())).toEqual([])

    expect(fireEvent.keyDown(files()[0], { key: 'Enter' })).toBe(false)
    expect(openPath()).toBe('shop/Wiring.scala')

    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'mapper' } })
    expect(fireEvent.keyDown(files()[0], { key: ' ' })).toBe(false)
    expect(openPath()).toBe('shop/order/Mapper.scala')
  })

  it('narrows the files by a part of the path, with slashes or with dots', () => {
    render(<ReportCoverage coverage={three} />)
    const search = screen.getByRole('searchbox')
    const names = () => files().map((option) => option.querySelector('span')?.textContent)

    fireEvent.change(search, { target: { value: 'shop/order' } })
    expect(names()).toEqual(['Handler.scala', 'Mapper.scala'])

    fireEvent.change(search, { target: { value: 'SHOP.Wiring' } })
    expect(names()).toEqual(['Wiring.scala'])

    fireEvent.change(search, { target: { value: '' } })
    expect(names()).toHaveLength(3)
  })

  it('keeps only the files with a gap when the box is checked, together with the search', () => {
    render(<ReportCoverage coverage={three} />)
    const names = () => files().map((option) => option.querySelector('span')?.textContent)

    fireEvent.click(screen.getByRole('checkbox', { name: 'Only files with a gap' }))
    expect(names()).toEqual(['Handler.scala', 'Mapper.scala'])

    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'wiring' } })
    expect(within(part('FileList')).getByText('No file matches.')).toBeTruthy()

    fireEvent.click(screen.getByRole('checkbox', { name: 'Only files with a gap' }))
    expect(names()).toEqual(['Wiring.scala'])
  })

  it('does not narrow the gaps with the search for a file', () => {
    render(<ReportCoverage coverage={three} />)

    fireEvent.change(screen.getByRole('searchbox'), { target: { value: 'wiring' } })

    expect(gaps()).toHaveLength(4)
  })

  it('draws no piece of the bar of a file for a kind of line that the file does not have', () => {
    render(<ReportCoverage coverage={three} />)

    const pieces = (option: HTMLElement) =>
      Array.from(option.querySelectorAll<HTMLElement>('[aria-hidden="true"] > span')).map((piece) => piece.style.flexGrow)
    expect(files().map(pieces)).toEqual([['3', '1', '2'], ['2', '1'], ['2']])
  })

  it('lists the lines with a gap of a file whose text the report does not hold', () => {
    render(<ReportCoverage coverage={three} />)

    fireEvent.click(files()[1])

    const view = part('SourceView')
    expect(openPath()).toBe('shop/order/Mapper.scala')
    expect(within(view).queryByRole('group')).toBeNull()
    expect(within(view).getByText('The report does not hold the text of this file. It holds the numbers of its lines.')).toBeTruthy()
    expect(within(view).getByText('Partly run: line 9.')).toBeTruthy()
    // The counts of the file still show.
    expect(texts(view.children[1].children).slice(0, 3)).toEqual(['✓ 2 covered', '~ 1 partly run', '✗ 0 never run'])
  })

  it('says so when the report lists a gap of a file that it does not hold', () => {
    const coverage = withCoverage({ files: [], gaps: [gap('shop.audit.Trail', 'Trail.scala', 7)], gapCount: 1 })
    render(<ReportCoverage coverage={coverage} />)

    expect(openPath()).toBe('shop/audit/Trail.scala')
    expect(within(part('SourceView')).getByText('The report does not hold this file.')).toBeTruthy()
    expect(within(part('FileList')).getByText('No file matches.')).toBeTruthy()
    expect(picked(gaps())).toEqual(['Trail.scala:7never runshop.audit.Trail'])
  })

  it('says how many gaps the list holds when the report keeps only a part of them', () => {
    render(<ReportCoverage coverage={withCoverage({ gapCount: 1234 })} />)

    expect(within(part('GapList')).getByRole('heading', { name: 'Gaps 1,234' })).toBeTruthy()
    expect(
      within(part('GapList')).getByText('The list holds 2 of the 1,234 gaps. The source of a file marks every gap of the file.'),
    ).toBeTruthy()
  })

  it('says no such thing when the list holds every gap', () => {
    render(<ReportCoverage coverage={three} />)

    expect(part('GapList').textContent).not.toMatch(/The list holds/)
  })

  it('lets a long class name break after a dot of its package', () => {
    render(<ReportCoverage coverage={three} />)

    const className = gaps()[0].querySelector(':scope > span:last-child')
    expect(className?.textContent).toBe('shop.order.Handler$')
    expect(className?.innerHTML).toBe('shop.<wbr>order.<wbr>Handler$')
  })

  it('lets a long name of a file break after its dot, in the list of gaps and in the list of files', () => {
    render(<ReportCoverage coverage={three} />)

    expect(gaps()[0].querySelector(':scope > span:first-child')?.innerHTML).toContain('Handler.<wbr>scala:20')
    expect(files()[0].innerHTML).toContain('Handler.<wbr>scala')
  })

  it('lets a long path break after a slash, in the list of files and above the source', () => {
    render(<ReportCoverage coverage={three} />)

    expect(files()[0].innerHTML).toContain('shop/<wbr>order')
    const path = within(part('SourceView')).getByRole('heading')
    expect(path.textContent).toBe('shop/order/Handler.scala')
    expect(path.querySelector('span')?.innerHTML).toBe('shop/<wbr>order/<wbr>Handler.scala')
  })

  it('shows numbers of zero in the colour of the text, since there is nothing to warn about', () => {
    const covered = withCoverage({ verdict: 'covered', why: [], gapCount: 0, gaps: [], files: [file('shop/Wiring.scala', [5, 6], [], [], 8)] })
    render(<ReportCoverage coverage={covered} />)
    const zeros = Array.from(part('CoverageSummary').querySelectorAll(':scope > div:nth-child(2) > div > div:first-child'))

    render(<ReportCoverage coverage={three} />)
    const counts = Array.from(document.querySelectorAll('[data-component="CoverageSummary"]')[1].querySelectorAll(':scope > div:nth-child(2) > div > div:first-child'))

    // A number of the files has one class. A number of gaps above zero has a second one, for its colour.
    expect(zeros.map((zero) => zero.classList.length)).toEqual([1, 1, 1])
    expect(counts.map((one) => one.classList.length)).toEqual([2, 2, 1])
  })

  it('says so when coverage was not measured, and shows nothing else', () => {
    render(<ReportCoverage coverage={withCoverage({ measured: false })} />)

    expect(screen.getByText('Coverage was not measured in this replay.')).toBeTruthy()
    expect(document.querySelectorAll('[data-component]')).toHaveLength(0)
  })

  it('says so when the report lists no source file', () => {
    render(<ReportCoverage coverage={withCoverage({ files: [], gaps: [], gapCount: 0, lines: 0, coveredLines: 0, classes: 0 })} />)

    expect(screen.getByText('The report lists no source file.')).toBeTruthy()
    expect(part('CoverageSummary')).toBeTruthy()
    expect(document.querySelectorAll('[data-component="SourceView"]')).toHaveLength(0)
  })
})

import { describe, expect, it } from 'vitest'
import type { Coverage, Gap, SourceFile } from './api.ts'
import {
  byGaps,
  coveredLine,
  fileName,
  filePackage,
  fileShare,
  filesLine,
  filterFiles,
  firstPlace,
  gapLineCount,
  gapMark,
  gapPath,
  gapsNote,
  gapsWithoutSource,
  listedGaps,
  markCounts,
  placeOfFile,
  placeOfGap,
  scrollForLine,
  sourceLines,
  stepGap,
  verdictBanner,
} from './coverage.ts'
import { sampleDoneId, sampleReport } from './test/sample.ts'

// The coverage of the frame "Report, Coverage": one file of 106 lines, 15 of them with code, and two gaps.
const sample = sampleReport(sampleDoneId).coverage
const pricing = sample.files[0]

function file(path: string, covered: number[], partlyRun: number[] = [], neverRun: number[] = []): SourceFile {
  return { path, covered, partlyRun, neverRun, source: [] }
}

function gap(className: string, sourceFile: string, line: number, kind = 'never run'): Gap {
  return { className, sourceFile, line, kind }
}

function withCoverage(changed: Partial<Coverage>): Coverage {
  return { ...sample, ...changed }
}

// Three files: one with three gaps, one with one gap, one with none. All of it is made up.
const mapper = file('shop/order/Mapper.scala', [3, 4], [9])
const handler = file('shop/order/Handler.scala', [10, 11, 12], [20], [30, 31])
const wiring = file('shop/Wiring.scala', [5, 6])
const three = withCoverage({
  files: [mapper, handler, wiring],
  gapCount: 4,
  gaps: [
    gap('shop.order.Mapper', 'Mapper.scala', 9, 'partly run'),
    gap('shop.order.Handler', 'Handler.scala', 31),
    gap('shop.order.Handler$', 'Handler.scala', 20, 'partly run'),
    gap('shop.order.Handler', 'Handler.scala', 30),
  ],
})

describe('the files of the tab Coverage', () => {
  it('names the file of the frame, its package and its share', () => {
    expect(fileName(pricing.path)).toBe('PricingAgent.scala')
    expect(filePackage(pricing.path)).toBe('replay/fixture')
    expect(fileShare(pricing)).toBe('86%')
    expect(gapLineCount(pricing)).toBe(2)
  })

  it('names a file that is in no folder', () => {
    expect(fileName('Main.scala')).toBe('Main.scala')
    expect(filePackage('Main.scala')).toBe('')
  })

  it('rounds a share down, so that 100% means every line', () => {
    expect(fileShare(file('A.scala', Array.from({ length: 999 }, (_, index) => index + 1), [], [1000]))).toBe('99%')
    expect(fileShare(file('A.scala', [1, 2, 3]))).toBe('100%')
    expect(fileShare(file('A.scala', [], [], [1]))).toBe('0%')
    expect(fileShare(file('A.scala', []))).toBe('0%')
  })

  it('puts the file with the most gaps first, and files with as many gaps in the order of their paths', () => {
    const other = file('shop/Audit.scala', [1])
    expect(byGaps([wiring, mapper, other, handler]).map((one) => one.path)).toEqual([
      'shop/order/Handler.scala',
      'shop/order/Mapper.scala',
      'shop/Audit.scala',
      'shop/Wiring.scala',
    ])
  })

  it('does not change the list that it sorts', () => {
    const files = [wiring, handler]
    byGaps(files)
    expect(files).toEqual([wiring, handler])
  })

  it('finds a file by a part of its path, with slashes or with dots, whatever the capitals', () => {
    const files = [handler, mapper, wiring]
    expect(filterFiles(files, 'mapper', false)).toEqual([mapper])
    expect(filterFiles(files, 'shop/order', false)).toEqual([handler, mapper])
    expect(filterFiles(files, 'shop.order', false)).toEqual([handler, mapper])
    expect(filterFiles(files, '  SHOP.Wiring ', false)).toEqual([wiring])
    expect(filterFiles(files, '', false)).toEqual(files)
    expect(filterFiles(files, 'billing', false)).toEqual([])
  })

  it('keeps only the files with a gap when that is asked, together with the search', () => {
    const files = [handler, mapper, wiring]
    expect(filterFiles(files, '', true)).toEqual([handler, mapper])
    expect(filterFiles(files, 'shop', true)).toEqual([handler, mapper])
    expect(filterFiles(files, 'wiring', true)).toEqual([])
  })
})

describe('the gaps of the tab Coverage', () => {
  it('knows the two kinds of gap of the framework', () => {
    expect(gapMark('never run')).toBe('neverRun')
    expect(gapMark('partly run')).toBe('partlyRun')
    expect(gapMark('covered')).toBeNull()
    expect(gapMark('')).toBeNull()
  })

  it('finds the path of the file of a gap from the package of its class', () => {
    expect(gapPath(sample.gaps[0])).toBe('replay/fixture/PricingAgent.scala')
    expect(gapPath(gap('shop.order.Handler$Inner', 'Handler.scala', 4))).toBe('shop/order/Handler.scala')
    expect(gapPath(gap('Main', 'Main.scala', 4))).toBe('Main.scala')
  })

  it('lists the two gaps of the frame', () => {
    expect(listedGaps(sample)).toEqual([
      {
        key: 'replay/fixture/PricingAgent.scala:84:replay.fixture.PricingHandler',
        path: 'replay/fixture/PricingAgent.scala',
        label: 'PricingAgent.scala:84',
        line: 84,
        kind: 'never run',
        mark: 'neverRun',
        className: 'replay.fixture.PricingHandler',
      },
      {
        key: 'replay/fixture/PricingAgent.scala:94:replay.fixture.PricingOutputMapper',
        path: 'replay/fixture/PricingAgent.scala',
        label: 'PricingAgent.scala:94',
        line: 94,
        kind: 'partly run',
        mark: 'partlyRun',
        className: 'replay.fixture.PricingOutputMapper',
      },
    ])
  })

  it('lists the gaps file after file in the order of the files, and down each file', () => {
    expect(listedGaps(three).map((one) => `${one.label} ${one.className}`)).toEqual([
      'Handler.scala:20 shop.order.Handler$',
      'Handler.scala:30 shop.order.Handler',
      'Handler.scala:31 shop.order.Handler',
      'Mapper.scala:9 shop.order.Mapper',
    ])
  })

  it('lists two classes with a gap on the same line as two gaps, in the order of their names', () => {
    const coverage = withCoverage({
      files: [handler],
      gaps: [gap('shop.order.Handler$', 'Handler.scala', 20), gap('shop.order.Handler', 'Handler.scala', 20)],
    })
    expect(listedGaps(coverage).map((one) => one.className)).toEqual(['shop.order.Handler', 'shop.order.Handler$'])
    expect(new Set(listedGaps(coverage).map((one) => one.key)).size).toBe(2)
  })

  it('puts a gap of a file that the report does not hold after the gaps of its files', () => {
    const coverage = withCoverage({
      files: [mapper],
      gaps: [gap('shop.audit.Trail', 'Trail.scala', 7), gap('shop.order.Mapper', 'Mapper.scala', 9, 'partly run')],
    })
    expect(listedGaps(coverage).map((one) => one.path)).toEqual(['shop/order/Mapper.scala', 'shop/audit/Trail.scala'])
  })

  it('names a gap by its line when the class names no file, and shows a kind that it does not know as it is', () => {
    const [listed] = listedGaps(withCoverage({ files: [], gaps: [gap('shop.order.Handler', '', 12, 'skipped')] }))
    expect(listed.label).toBe('line 12')
    expect(listed.path).toBe('shop/order')
    expect(listed.kind).toBe('skipped')
    expect(listed.mark).toBeNull()
  })

  it('says how many gaps the list holds when the report keeps only a part of them', () => {
    expect(gapsNote(sample)).toBeNull()
    expect(gapsNote(three)).toBeNull()
    expect(gapsNote(withCoverage({ gapCount: 1234 }))).toBe(
      'The list holds 2 of the 1,234 gaps. The source of a file marks every gap of the file.',
    )
  })
})

describe('where the tab Coverage looks', () => {
  const gaps = listedGaps(three)

  it('opens on the first gap of the list', () => {
    expect(firstPlace(listedGaps(sample), sample.files)).toEqual({ path: 'replay/fixture/PricingAgent.scala', gap: 0 })
    expect(firstPlace(gaps, three.files)).toEqual({ path: 'shop/order/Handler.scala', gap: 0 })
  })

  it('opens the first file at its top when the report has no gap, and nothing when it has no file', () => {
    expect(firstPlace([], [wiring, file('shop/Audit.scala', [1])])).toEqual({ path: 'shop/Audit.scala', gap: null })
    expect(firstPlace([], [])).toBeNull()
  })

  it('opens the file of a gap with that gap picked', () => {
    expect(placeOfGap(gaps, 3)).toEqual({ path: 'shop/order/Mapper.scala', gap: 3 })
  })

  it('opens a file at its first listed gap, or at its top when it has none', () => {
    const now = { path: 'shop/order/Handler.scala', gap: 2 }
    expect(placeOfFile(gaps, 'shop/order/Mapper.scala', now)).toEqual({ path: 'shop/order/Mapper.scala', gap: 3 })
    expect(placeOfFile(gaps, 'shop/Wiring.scala', now)).toEqual({ path: 'shop/Wiring.scala', gap: null })
    expect(placeOfFile(gaps, 'shop/order/Handler.scala', null)).toEqual({ path: 'shop/order/Handler.scala', gap: 0 })
  })

  it('keeps the place on a click on the file that is open already', () => {
    const now = { path: 'shop/order/Handler.scala', gap: 2 }
    expect(placeOfFile(gaps, 'shop/order/Handler.scala', now)).toBe(now)
  })

  it('steps to the next and to the previous gap, into the next file too', () => {
    expect(stepGap(gaps, { path: 'shop/order/Handler.scala', gap: 0 }, 1)).toEqual({ path: 'shop/order/Handler.scala', gap: 1 })
    expect(stepGap(gaps, { path: 'shop/order/Handler.scala', gap: 2 }, 1)).toEqual({ path: 'shop/order/Mapper.scala', gap: 3 })
    expect(stepGap(gaps, { path: 'shop/order/Mapper.scala', gap: 3 }, -1)).toEqual({ path: 'shop/order/Handler.scala', gap: 2 })
  })

  it('steps around the two ends of the list', () => {
    expect(stepGap(gaps, { path: 'shop/order/Mapper.scala', gap: 3 }, 1)).toEqual({ path: 'shop/order/Handler.scala', gap: 0 })
    expect(stepGap(gaps, { path: 'shop/order/Handler.scala', gap: 0 }, -1)).toEqual({ path: 'shop/order/Mapper.scala', gap: 3 })
  })

  it('steps to the first gap going forward and to the last going back, when no gap is picked', () => {
    const top = { path: 'shop/Wiring.scala', gap: null }
    expect(stepGap(gaps, top, 1)).toEqual({ path: 'shop/order/Handler.scala', gap: 0 })
    expect(stepGap(gaps, top, -1)).toEqual({ path: 'shop/order/Mapper.scala', gap: 3 })
    expect(stepGap(gaps, null, 1)).toEqual({ path: 'shop/order/Handler.scala', gap: 0 })
  })

  it('stays where it is when the report lists no gap', () => {
    const top = { path: 'shop/Wiring.scala', gap: null }
    expect(stepGap([], top, 1)).toBe(top)
    expect(stepGap([], null, -1)).toBeNull()
  })
})

describe('the source of a file', () => {
  it('gives every line of the file of the frame its number, its text and its mark', () => {
    const lines = sourceLines(pricing)
    expect(lines).toHaveLength(106)
    expect(lines[0]).toEqual({ number: 1, code: 'package replay.fixture', mark: null })
    expect(lines[72]).toEqual({
      number: 73,
      code: '  override def handle(input: PricingInput): Future[(TaskOutcome, Option[PricingOutput])] =',
      mark: 'covered',
    })
    expect(lines[83].mark).toBe('neverRun')
    expect(lines[93].mark).toBe('partlyRun')
    expect(lines[97]).toEqual({ number: 98, code: '', mark: null })
  })

  it('marks the lines that the frame marks, and no other line', () => {
    const marked = sourceLines(pricing).filter((line) => line.mark !== null)
    expect(marked.map((line) => `${line.number} ${line.mark}`)).toEqual([
      '65 covered',
      '73 covered',
      '74 covered',
      '75 covered',
      '76 covered',
      '78 covered',
      '80 covered',
      '81 covered',
      '82 covered',
      '83 covered',
      '84 neverRun',
      '91 covered',
      '92 covered',
      '93 covered',
      '94 partlyRun',
    ])
  })

  it('has no line for a file whose text the report does not hold', () => {
    expect(sourceLines(handler)).toEqual([])
  })

  it('counts the lines of each mark, as the legend of the frame does', () => {
    expect(markCounts(pricing)).toEqual([
      { key: 'covered', sign: '✓', text: '13 covered' },
      { key: 'partlyRun', sign: '~', text: '1 partly run' },
      { key: 'neverRun', sign: '✗', text: '1 never run' },
    ])
  })

  it('lists the lines with a gap of a file whose text the report does not hold', () => {
    expect(gapsWithoutSource(handler)).toEqual(['Never run: lines 30, 31.', 'Partly run: line 20.'])
    expect(gapsWithoutSource(mapper)).toEqual(['Partly run: line 9.'])
    expect(gapsWithoutSource(wiring)).toEqual([])
  })

  it('scrolls the line of the gap of the frame so that the lines 69 to 98 show', () => {
    // The view of the frame shows 30 lines of 24px. Its first line is line 69, so 68 lines are above it.
    expect(scrollForLine(84, 720)).toBe(68 * 24)
  })

  it('scrolls by whole lines, also in a view that is not a whole number of lines high', () => {
    expect(scrollForLine(84, 705)).toBe(68 * 24)
    expect(scrollForLine(84, 700)).toBe(68 * 24)
    expect(scrollForLine(84, 240)).toBe(78 * 24)
    expect(scrollForLine(500, 613) % 24).toBe(0)
  })

  it('stays at the top for a line near the top of the file', () => {
    expect(scrollForLine(1, 720)).toBe(0)
    expect(scrollForLine(15, 720)).toBe(0)
    expect(scrollForLine(17, 720)).toBe(24)
  })
})

describe('the summary of the tab Coverage', () => {
  it('gives the two lines of the frame under the numbers', () => {
    expect(coveredLine(sample)).toBe('lines fully run · 13 of 15 lines with code')
    expect(filesLine(sample)).toBe('source file, 3 classes')
  })

  it('counts one line, one class and several files in words that fit', () => {
    expect(coveredLine(withCoverage({ lines: 1, coveredLines: 1 }))).toBe('lines fully run · 1 of 1 line with code')
    expect(coveredLine(withCoverage({ lines: 12_500, coveredLines: 11_250 }))).toBe(
      'lines fully run · 11,250 of 12,500 lines with code',
    )
    expect(filesLine(withCoverage({ files: [handler, mapper], classes: 1 }))).toBe('source files, 1 class')
    expect(filesLine(withCoverage({ files: [], classes: 0 }))).toBe('source files, 0 classes')
  })

  it('gives the verdict of the frame as a warning with its reason', () => {
    expect(verdictBanner(sample)).toEqual({
      tone: 'warn',
      title: 'No verdict.',
      text: 'The window is 1 full day. At least 3 are needed.',
    })
  })

  it('gives a good verdict, and says what it means when the framework gives no reason', () => {
    expect(verdictBanner(withCoverage({ verdict: 'covered', why: [] }))).toEqual({
      tone: 'ok',
      title: 'Covered.',
      text: 'Every line with code was fully run.',
    })
  })

  it('gives a bad verdict with all its reasons, each as a sentence', () => {
    expect(
      verdictBanner(withCoverage({ verdict: 'not covered', why: ['2 lines were never or only partly run', '1 hours are not done'] })),
    ).toEqual({
      tone: 'bad',
      title: 'Not covered.',
      text: '2 lines were never or only partly run. 1 hour is not done.',
    })
  })

  it('takes a verdict that it does not know as a warning, and an empty one as no verdict', () => {
    expect(verdictBanner(withCoverage({ verdict: 'unsure', why: [] }))).toEqual({ tone: 'warn', title: 'Unsure.', text: '' })
    expect(verdictBanner(withCoverage({ verdict: '', why: [] }))).toEqual({ tone: 'warn', title: 'No verdict.', text: '' })
  })
})

import type { Coverage, Gap, SourceFile } from './api.ts'
import { count } from './format.ts'
import { whySentence } from './report.ts'

// The rules of the tab Coverage: the files, the gaps, and the source of one file with a mark on each line.
// They are plain functions, so that they can be tested without a page.

// What the replayed runs did with a line that holds code.
export type LineMark = 'covered' | 'partlyRun' | 'neverRun'

// The sign and the word of each mark. The sign stands next to the line, so that colour is not the only sign.
export const lineMarks: Record<LineMark, { sign: string; word: string }> = {
  covered: { sign: '✓', word: 'covered' },
  partlyRun: { sign: '~', word: 'partly run' },
  neverRun: { sign: '✗', word: 'never run' },
}

export const lineMarkKeys: LineMark[] = ['covered', 'partlyRun', 'neverRun']

// The mark of a gap, from the word of the framework for its kind.
export function gapMark(kind: string): LineMark | null {
  return kind === 'never run' ? 'neverRun' : kind === 'partly run' ? 'partlyRun' : null
}

// How many lines of a file have a gap: they were never run, or only partly.
export function gapLineCount(file: SourceFile): number {
  return file.partlyRun.length + file.neverRun.length
}

function inOrder(one: string, other: string): number {
  return one < other ? -1 : one > other ? 1 : 0
}

// The files with a gap come first, the one with the most gaps at the top: they are what an engineer opens.
// Files with the same number of gaps stand in the order of their paths.
export function byGaps(files: SourceFile[]): SourceFile[] {
  return [...files].sort((one, other) => gapLineCount(other) - gapLineCount(one) || inOrder(one.path, other.path))
}

// The name of a file without its folders, like PricingAgent.scala.
export function fileName(path: string): string {
  return path.slice(path.lastIndexOf('/') + 1)
}

// The folders of a file, like replay/fixture. They are the package of its code.
export function filePackage(path: string): string {
  return path.slice(0, Math.max(path.lastIndexOf('/'), 0))
}

// The share of the lines with code of a file that were fully run, in whole percent.
// It is rounded down, so that 100% always means every line.
export function fileShare(file: SourceFile): string {
  const lines = file.covered.length + gapLineCount(file)
  return `${lines === 0 ? 0 : Math.floor((file.covered.length * 100) / lines)}%`
}

// The files that the search box and the check box leave. The search looks at the path of a file,
// written with slashes or, like a package, with dots.
export function filterFiles(files: SourceFile[], search: string, onlyGaps: boolean): SourceFile[] {
  const wanted = search.trim().toLowerCase()
  return files.filter((file) => {
    if (onlyGaps && gapLineCount(file) === 0) return false
    const path = file.path.toLowerCase()
    return path.includes(wanted) || path.replaceAll('/', '.').includes(wanted)
  })
}

// The path of the file of a gap, as the files of the report name it: the package of the class as folders,
// then the name of the file. The gap itself holds only the name of its file.
export function gapPath(gap: Gap): string {
  const folders = gap.className.split('.').slice(0, -1)
  return [...folders, gap.sourceFile].filter((part) => part !== '').join('/')
}

// One gap of the list: a line of a file that a class never ran, or ran only partly.
export type ListedGap = {
  key: string
  path: string
  // The name of the file and the line, like PricingAgent.scala:84.
  label: string
  line: number
  // The word of the framework for the gap: never run, or partly run.
  kind: string
  mark: LineMark | null
  className: string
}

// The gaps that the report lists, file after file in the order of the list of files, and down each file.
// So the list reads like the files do, and a step to the next gap goes down a file before it leaves it.
export function listedGaps(coverage: Coverage): ListedGap[] {
  const place = new Map(byGaps(coverage.files).map((file, index) => [file.path, index]))
  const placeOf = (path: string) => place.get(path) ?? place.size
  return coverage.gaps
    .map((gap) => {
      const path = gapPath(gap)
      return {
        key: `${path}:${gap.line}:${gap.className}`,
        path,
        label: gap.sourceFile === '' ? `line ${gap.line}` : `${gap.sourceFile}:${gap.line}`,
        line: gap.line,
        kind: gap.kind,
        mark: gapMark(gap.kind),
        className: gap.className,
      }
    })
    .sort(
      (one, other) =>
        placeOf(one.path) - placeOf(other.path) ||
        inOrder(one.path, other.path) ||
        one.line - other.line ||
        inOrder(one.className, other.className),
    )
}

// Where the tab looks: the file that is open, and the gap of the list that is picked, if one is.
// A gap is named by its place in the list of gaps.
export type Place = {
  path: string
  gap: number | null
}

// The tab opens on the first gap of the list. A report with no gap opens its first file.
export function firstPlace(gaps: ListedGap[], files: SourceFile[]): Place | null {
  if (gaps.length > 0) return placeOfGap(gaps, 0)
  const sorted = byGaps(files)
  return sorted.length > 0 ? { path: sorted[0].path, gap: null } : null
}

export function placeOfGap(gaps: ListedGap[], gap: number): Place {
  return { path: gaps[gap].path, gap }
}

// What a click on a file opens: the first listed gap of the file, or its top when it has none.
// A click on the file that is open already keeps the place.
export function placeOfFile(gaps: ListedGap[], path: string, now: Place | null): Place {
  if (now !== null && now.path === path) return now
  const gap = gaps.findIndex((found) => found.path === path)
  return { path, gap: gap < 0 ? null : gap }
}

// The gap after or before the picked one in the list, around its two ends. With no gap picked,
// a step forward goes to the first gap and a step back to the last.
export function stepGap(gaps: ListedGap[], now: Place | null, direction: 1 | -1): Place | null {
  const total = gaps.length
  if (total === 0) return now
  const from = now?.gap ?? (direction === 1 ? -1 : total)
  return placeOfGap(gaps, (from + direction + total) % total)
}

// One line of a source file. A line without a mark holds no code of the scope.
export type SourceLine = {
  number: number
  code: string
  mark: LineMark | null
}

export function sourceLines(file: SourceFile): SourceLine[] {
  const marks = new Map<number, LineMark>()
  for (const key of lineMarkKeys) for (const line of file[key]) marks.set(line, key)
  return file.source.map((code, index) => ({ number: index + 1, code, mark: marks.get(index + 1) ?? null }))
}

// The height of one line of the source in pixels. The style sheet of the source view holds the same number.
export const sourceLineHeight = 24

// How far down the source is scrolled to show a line in the middle of a view of the given height.
// It is a whole number of lines, so that the first line that shows is not cut.
export function scrollForLine(line: number, viewHeight: number): number {
  const top = (line - 1) * sourceLineHeight - viewHeight / 2
  return Math.max(0, Math.round(top / sourceLineHeight) * sourceLineHeight)
}

// The counts of the legend above the source of a file, like 13 covered.
export function markCounts(file: SourceFile): { key: LineMark; sign: string; text: string }[] {
  return lineMarkKeys.map((key) => ({
    key,
    sign: lineMarks[key].sign,
    text: `${count(file[key].length)} ${lineMarks[key].word}`,
  }))
}

// What stands in place of the source when the report does not hold it: the numbers of the lines with a gap.
export function gapsWithoutSource(file: SourceFile): string[] {
  const list = (word: string, lines: number[]) =>
    lines.length === 0 ? [] : [`${word}: ${lines.length === 1 ? 'line' : 'lines'} ${lines.join(', ')}.`]
  return [...list('Never run', file.neverRun), ...list('Partly run', file.partlyRun)]
}

// The verdict of the framework on the coverage, with its reasons: good, bad, or a warning when there is no verdict.
export type VerdictBanner = {
  tone: 'ok' | 'warn' | 'bad'
  title: string
  text: string
}

export function verdictBanner(coverage: Coverage): VerdictBanner {
  const tone = coverage.verdict === 'covered' ? 'ok' : coverage.verdict === 'not covered' ? 'bad' : 'warn'
  const verdict = coverage.verdict.trim() === '' ? 'no verdict' : coverage.verdict.trim()
  const reasons = coverage.why.map(whySentence).join(' ')
  return {
    tone,
    title: `${verdict[0].toUpperCase()}${verdict.slice(1)}.`,
    text: reasons !== '' ? reasons : tone === 'ok' ? 'Every line with code was fully run.' : '',
  }
}

// The line under the share of covered lines, and the line under the number of source files.
export function coveredLine(coverage: Coverage): string {
  return `lines fully run · ${count(coverage.coveredLines)} of ${count(coverage.lines)} ${coverage.lines === 1 ? 'line' : 'lines'} with code`
}

export function filesLine(coverage: Coverage): string {
  const files = coverage.files.length === 1 ? 'source file' : 'source files'
  return `${files}, ${count(coverage.classes)} ${coverage.classes === 1 ? 'class' : 'classes'}`
}

// The note under the list of gaps when the report keeps only a part of them.
export function gapsNote(coverage: Coverage): string | null {
  if (coverage.gapCount <= coverage.gaps.length) return null
  return (
    `The list holds ${count(coverage.gaps.length)} of the ${count(coverage.gapCount)} gaps. ` +
    'The source of a file marks every gap of the file.'
  )
}

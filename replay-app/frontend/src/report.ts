import type { Counts, Coverage, Difference, Group, Report, ReportHour, Rule, Verdict } from './api.ts'
import {
  compact,
  count,
  duration,
  hourClock,
  hourCount,
  hourDay,
  hourKey,
  megabytes,
  plural,
  share,
  verdictRows,
  verdictWords,
} from './format.ts'

// The rules of the report of a replay that is done. They are plain functions, so that they can be tested without a page.

// The tabs of the report, in their order. The address of the page holds the key of the open tab.
export const tabKeys = ['overview', 'not-a-match', 'rules', 'coverage', 'resources', 'hours'] as const

export type TabKey = (typeof tabKeys)[number]

export const tabWords: Record<TabKey, string> = {
  overview: 'Overview',
  'not-a-match': 'Not a Match',
  rules: 'Rules',
  coverage: 'Coverage',
  resources: 'Resources',
  hours: 'Hours',
}

// The tab that an address names. An address with no tab, or with a name that the report does not have,
// opens the Overview.
export function tabOf(value: string | null): TabKey {
  return tabKeys.find((key) => key === value) ?? 'overview'
}

// The tab that a key moves to from the open tab: the arrow keys go to the next tab and to the one before,
// around the two ends, and Home and End go to the first and the last tab. Any other key moves nowhere.
export function tabForKey(open: TabKey, key: string): TabKey | null {
  const at = tabKeys.indexOf(open)
  switch (key) {
    case 'ArrowRight':
      return tabKeys[(at + 1) % tabKeys.length]
    case 'ArrowLeft':
      return tabKeys[(at + tabKeys.length - 1) % tabKeys.length]
    case 'Home':
      return tabKeys[0]
    case 'End':
      return tabKeys[tabKeys.length - 1]
    default:
      return null
  }
}

// The id of a tab, and of the panel under the tabs. The panel names its tab with them, and a tab its panel.
export function tabId(tab: TabKey): string {
  return `report-tab-${tab}`
}

export const reportPanelId = 'report-panel'

// The small count next to the name of a tab. Overview and Resources have none.
export function tabCount(tab: TabKey, report: Report): string | null {
  switch (tab) {
    case 'not-a-match':
      return count(report.groups.length)
    case 'rules':
      return count(report.rules.length)
    case 'coverage':
      return report.coverage.measured ? plural(report.coverage.gapCount, 'gap') : null
    case 'hours':
      return count(report.hours.length)
    default:
      return null
  }
}

// The three verdicts that are not a Match, in the order of the report.
export type NotMatch = Exclude<Verdict, 'match'>

export const notMatch: NotMatch[] = ['expected', 'mismatch', 'couldnt']

function groupsOf(groups: Group[], verdict: Verdict): number {
  return groups.filter((group) => group.verdict === verdict).length
}

// ---------- Overview: the five tiles and the bar under them ----------

export type Tile = {
  key: 'runs' | Verdict
  name: string
  value: string
  line: string
}

// The five tiles: all recorded runs, then the share of each verdict.
export function verdictTiles(report: Report): Tile[] {
  const { totals, groups } = report
  const runs = compact(totals.runs)
  const inHours = `in ${hourCount(report.hours.length)}`
  return [
    {
      key: 'runs',
      name: 'Recorded runs',
      value: runs,
      // The exact count stands under a count that is written in short, like 120K.
      line: runs === count(totals.runs) ? inHours : `${count(totals.runs)} ${inHours}`,
    },
    ...verdictRows(totals).map((row): Tile => {
      const inGroups = row.verdict === 'match' ? 0 : groupsOf(groups, row.verdict)
      return {
        key: row.verdict,
        name: verdictWords[row.verdict],
        value: share(row.runs, totals.runs),
        line: inGroups > 0 ? `${plural(row.runs, 'run')} · ${plural(inGroups, 'group')}` : plural(row.runs, 'run'),
      }
    }),
  ]
}

// One piece of the bar of verdicts. Match takes the room that the other pieces leave, so it has no width of its own.
export type BarPiece = {
  verdict: Verdict
  width: string | null
  // A small share still shows: the piece is never narrower than this, in px.
  minWidth: number
}

// The pieces of the bar of verdicts. A verdict with no run has no piece.
export function verdictBar(totals: Counts): BarPiece[] {
  return verdictRows(totals)
    .filter((row) => row.runs > 0)
    .map((row) => {
      const percentage = (row.runs * 100) / totals.runs
      return {
        verdict: row.verdict,
        width: row.verdict === 'match' ? null : `${percentage.toFixed(2)}%`,
        minWidth: percentage >= 1 ? 10 : percentage >= 0.1 ? 6 : 4,
      }
    })
}

// What a screen reader reads for the bar of verdicts.
export function verdictBarLabel(totals: Counts): string {
  return verdictRows(totals)
    .map((row) => `${verdictWords[row.verdict]} ${count(row.runs)}`)
    .join(', ')
}

// ---------- Overview: the runs that are not a Match, for each hour ----------

// A chart has one bar for each hour, up to this many hours. A longer time range has one bar for each day.
export const maxHourBars = 72

// The height of the chart, in px.
export const chartHeight = 200

export type ChartBar = {
  // The hour or the day of the bar, as the framework writes it: 2026120114 or 20261201.
  key: string
  // The same for a reader: 14:00, 1 Dec 14:00 or 1 Dec.
  name: string
  expected: number
  mismatch: number
  couldnt: number
  total: number
  // The hours of the bar that are not done.
  failedHours: number
}

// A label under the chart. It starts at the bar `at`, and has room up to the next label: `span` bars.
export type AxisLabel = {
  at: number
  span: number
  text: string
  // The day, under the time of day. Only a time range of more than one day shows it.
  day: string | null
}

export type NotAMatchChart = {
  per: 'hour' | 'day'
  bars: ChartBar[]
  // The lines of the value axis, from the top one down to 0. Empty when every run is a Match.
  ticks: number[]
  labels: AxisLabel[]
}

// Whether the hours of a report belong to more than one day. Then an hour is named with its day.
export function manyDays(hours: ReportHour[]): boolean {
  return hours.length > 0 && hours[0].hour.slice(0, 8) !== hours[hours.length - 1].hour.slice(0, 8)
}

// A round step for an axis of counts: 1, 2, 5, 10, 20, 25, 50, 100 and so on. It is never smaller than `raw`.
export function countStep(raw: number): number {
  if (raw <= 1) return 1
  let power = 1
  while (power * 10 <= raw) power *= 10
  const found = [1, 2, 2.5, 5].map((factor) => factor * power).find((step) => step >= raw && Number.isInteger(step))
  return found ?? power * 10
}

// A label for every hour, or for every 2nd, 3rd, 4th, 6th or 12th: at most 8 labels, at hours that divide a day.
function hourLabelEvery(bars: number): number {
  return [1, 2, 3, 4, 6, 12].find((every) => bars / every <= 8) ?? 24
}

function axisLabels(bars: ChartBar[], per: 'hour' | 'day', days: boolean): AxisLabel[] {
  const every = per === 'hour' ? hourLabelEvery(bars.length) : bars.length <= 8 ? 1 : 2
  const labelled = bars
    .map((bar, index) => ({ bar, index }))
    .filter(({ bar, index }) => (per === 'hour' ? Number(bar.key.slice(8, 10)) % every === 0 : index % every === 0))
  return labelled.map(({ bar, index }, position) => {
    const next = position + 1 < labelled.length ? labelled[position + 1].index : bars.length
    const startsDay = position === 0 || bar.key.slice(8, 10) === '00'
    return {
      at: index,
      span: next - index,
      text: per === 'hour' ? hourClock(bar.key) : hourDay(bar.key),
      day: per === 'hour' && days && startsDay ? hourDay(bar.key) : null,
    }
  })
}

// The chart of the runs that are not a Match: one bar for each hour, or for each day of a long time range.
export function notAMatchChart(hours: ReportHour[]): NotAMatchChart {
  const per = hours.length > maxHourBars ? 'day' : 'hour'
  const days = manyDays(hours)
  const bars: ChartBar[] = []
  for (const hour of hours) {
    const key = per === 'day' ? hour.hour.slice(0, 8) : hour.hour
    let bar = bars[bars.length - 1]
    if (bar === undefined || bar.key !== key) {
      const name = per === 'day' ? hourDay(key) : days ? `${hourDay(key)} ${hourClock(key)}` : hourClock(key)
      bar = { key, name, expected: 0, mismatch: 0, couldnt: 0, total: 0, failedHours: 0 }
      bars.push(bar)
    }
    bar.expected += hour.counts.expected
    bar.mismatch += hour.counts.mismatch
    bar.couldnt += hour.counts.couldnt
    bar.total += hour.counts.expected + hour.counts.mismatch + hour.counts.couldnt
    bar.failedHours += hour.done ? 0 : 1
  }
  const highest = Math.max(0, ...bars.map((bar) => bar.total))
  const ticks: number[] = []
  if (highest > 0) {
    const step = countStep(highest / 4)
    for (let value = Math.ceil(highest / step) * step; value >= 0; value -= step) ticks.push(value)
  }
  return { per, bars, ticks, labels: axisLabels(bars, per, days) }
}

// A value of the axis, like 150, 1,500, 12.5K or 1.5M. The whole axis is written in the unit of its top value.
export function axisValue(value: number, top: number): string {
  const short = (divided: number) => divided.toLocaleString('en-US', { maximumFractionDigits: 2 })
  if (value === 0) return '0'
  if (top >= 1e6) return `${short(value / 1e6)}M`
  if (top >= 1e4) return `${short(value / 1e3)}K`
  return count(value)
}

// The first of the highest bars, or nothing when every run is a Match.
function highestBar(chart: NotAMatchChart): ChartBar | null {
  return chart.bars.reduce<ChartBar | null>(
    (best, bar) => (bar.total > (best === null ? 0 : best.total) ? bar : best),
    null,
  )
}

// What a screen reader reads for the chart.
export function chartLabel(chart: NotAMatchChart): string {
  const highest = highestBar(chart)
  if (highest === null) return 'Every recorded run is a Match.'
  if (chart.bars.length === 1) return `Runs that are not a Match in the one ${chart.per}: ${count(highest.total)}.`
  const where = chart.per === 'hour' ? 'at' : 'on'
  return (
    `Runs that are not a Match for each of the ${count(chart.bars.length)} ${chart.per}s. ` +
    `Highest ${where} ${highest.name} with ${plural(highest.total, 'run')}.`
  )
}

// What the pointer reads on one bar.
export function barTip(bar: ChartBar): string {
  const counts =
    `${bar.name} · ${verdictWords.mismatch} ${count(bar.mismatch)}` +
    ` · ${verdictWords.couldnt} ${count(bar.couldnt)} · ${verdictWords.expected} ${count(bar.expected)}`
  return bar.failedHours > 0 ? `${counts} · ${plural(bar.failedHours, 'hour')} failed` : counts
}

// ---------- Overview: the sign-off ----------

// A fact of the sign-off is good, bad, a warning, or a note.
export type SignOffMark = 'ok' | 'bad' | 'warn' | 'info'

export type SignOff = {
  mark: SignOffMark
  fact: string
  detail: string
}

// One reason of the coverage verdict, as a sentence. The framework writes it as a part of a sentence.
export function whySentence(why: string): string {
  const days = /^the window is (\d+) full days, at least (\d+) are needed$/.exec(why)
  if (days !== null) {
    return `The window is ${days[1]} full ${days[1] === '1' ? 'day' : 'days'}. At least ${days[2]} are needed.`
  }
  if (why === '1 hours are not done') return '1 hour is not done.'
  if (why === '1 lines were never or only partly run') return '1 line was never or only partly run.'
  const text = why.trim()
  if (text === '') return ''
  const sentence = text[0].toUpperCase() + text.slice(1)
  return /[.!?]$/.test(sentence) ? sentence : `${sentence}.`
}

function coverageDetail(coverage: Coverage): string {
  if (coverage.why.length > 0) return coverage.why.map(whySentence).join(' ')
  if (!coverage.measured) return 'Coverage was not measured.'
  return `${count(coverage.coveredLines)} of ${plural(coverage.lines, 'line')} with code fully run.`
}

function unusedRules(rules: Rule[]): Rule[] {
  return rules.filter((rule) => rule.status === 'approved' && rule.hits === 0)
}

function proposedRules(rules: Rule[]): Rule[] {
  return rules.filter((rule) => rule.status !== 'approved')
}

// The facts that a reviewer needs before the new code can replace the old one.
export function signOff(report: Report): SignOff[] {
  const { totals, groups, hours, coverage } = report
  const failed = hours.filter((hour) => !hour.done)
  const facts: SignOff[] = []

  if (failed.length > 0) {
    facts.push({
      mark: 'bad',
      fact: `${count(failed.length)} of ${plural(hours.length, 'hour')} failed`,
      detail: `First: ${hourKey(failed[0].hour)}, ${failed[0].failure ?? 'no reason recorded'}`,
    })
  } else {
    facts.push({
      mark: 'ok',
      fact: hours.length === 1 ? 'The hour finished' : `All ${count(hours.length)} hours finished`,
      detail: `${plural(totals.runs, 'run')} replayed`,
    })
  }

  if (totals.mismatch > 0) {
    facts.push({
      mark: 'bad',
      fact: `${plural(totals.mismatch, 'run')} ${totals.mismatch === 1 ? 'is' : 'are'} a Mismatch`,
      detail: `${plural(groupsOf(groups, 'mismatch'), 'group')}. Fix the new path, or cover it with an approved rule.`,
    })
  } else {
    facts.push({
      mark: 'ok',
      fact: 'No run is a Mismatch',
      detail:
        totals.expected > 0 ? 'Every difference is covered by an approved rule.' : 'No replayed run has a difference.',
    })
  }

  if (totals.couldnt > 0) {
    facts.push({
      mark: 'warn',
      fact: `${plural(totals.couldnt, 'run')} could not be replayed`,
      detail: `${plural(groupsOf(groups, 'couldnt'), 'group')}, ${share(totals.couldnt, totals.runs)} of all runs`,
    })
  } else {
    facts.push({
      mark: 'ok',
      fact: 'Every run could be replayed',
      detail: 'No run was left out of the comparison.',
    })
  }

  facts.push({
    mark: coverage.verdict === 'covered' ? 'ok' : coverage.verdict === 'not covered' ? 'bad' : 'warn',
    fact: `Coverage: ${coverage.verdict}`,
    detail: coverageDetail(coverage),
  })

  const unused = unusedRules(report.rules)
  if (unused.length > 0) {
    facts.push({
      mark: 'info',
      fact: `${plural(unused.length, 'approved rule')} never used`,
      detail: `${unused.length === 1 ? 'Candidate' : 'Candidates'} to delete: ${unused.map((rule) => rule.id).join(', ')}`,
    })
  }

  const proposed = proposedRules(report.rules)
  if (proposed.length > 0) {
    facts.push({
      mark: 'info',
      fact: `${plural(proposed.length, 'rule')} only proposed`,
      detail: proposed.map((rule) => `${rule.id} would cover ${plural(rule.proposedHits, 'run')}`).join('; '),
    })
  }

  return facts
}

// ---------- Overview: the largest groups, coverage, time and memory ----------

// The groups, the one with the most runs first. Groups of the same size keep the order of the report.
export function bySize(groups: Group[]): Group[] {
  return [...groups].sort((one, other) => other.runs - one.runs)
}

// The Overview shows this many of the largest groups.
export const largestGroupCount = 6

// A group is known by its verdict, the kind of its reason and its reason: the framework makes one group of each.
export function groupKey(group: Group): string {
  return `${group.verdict} ${group.reasonKind} ${group.reason}`
}

// The lines with code, by what the replayed runs did with them.
export type LineCounts = {
  covered: number
  partlyRun: number
  neverRun: number
}

export function lineCounts(coverage: Coverage): LineCounts {
  const counts: LineCounts = { covered: 0, partlyRun: 0, neverRun: 0 }
  for (const file of coverage.files) {
    counts.covered += file.covered.length
    counts.partlyRun += file.partlyRun.length
    counts.neverRun += file.neverRun.length
  }
  return counts
}

// The line under the share of covered lines.
export function coverageLine(coverage: Coverage): string {
  return (
    `${count(coverage.coveredLines)} of ${plural(coverage.lines, 'line')} with code fully run` +
    ` · verdict: ${coverage.verdict}`
  )
}

export type Fact = {
  name: string
  value: string
}

// The peaks that the Overview names, by the key of their measure in the report.
const peaks: [string, string][] = [
  ['processMb', 'Peak memory, all JVMs'],
  ['workerHeapMb', 'Peak heap of a worker'],
  ['diskMb', 'Peak disk use'],
]

// What the replay cost. `wallMs` is the time from the start of the replay to its end, the pull included.
// A peak shows only when the report has samples of its measure.
export function timeAndMemory(report: Report, wallMs: number | null): Fact[] {
  const wall = wallMs !== null && wallMs > 0 ? wallMs : report.timings.wallMs
  const facts: Fact[] = [
    { name: 'Wall time', value: wall > 0 ? duration(wall) : 'not recorded' },
    { name: 'Sync, all workers', value: report.timings.syncMs > 0 ? duration(report.timings.syncMs) : 'nothing pulled' },
    { name: 'Replay, all workers', value: report.timings.replayMs > 0 ? duration(report.timings.replayMs) : 'none' },
  ]
  for (const [key, name] of peaks) {
    const series = report.resources.find((found) => found.key === key && found.points.length > 0)
    if (series !== undefined) facts.push({ name, value: `${count(Math.round(series.peak))} ${series.unit}` })
  }
  return facts
}

// ---------- Not a Match: the groups ----------

// What the chips above the groups choose: every group, or the groups of one verdict.
export type GroupFilter = 'all' | NotMatch

export const groupFilters: GroupFilter[] = ['all', ...notMatch]

export function groupFilterWord(filter: GroupFilter): string {
  return filter === 'all' ? 'All' : verdictWords[filter]
}

// How many groups each chip stands for.
export function groupCounts(groups: Group[]): Record<GroupFilter, number> {
  return {
    all: groups.length,
    expected: groupsOf(groups, 'expected'),
    mismatch: groupsOf(groups, 'mismatch'),
    couldnt: groupsOf(groups, 'couldnt'),
  }
}

// The hours of a group, from its first to its last, like 08:00 → 19:00. `days` adds the day: 1 Dec 08:00.
export function groupHours(group: Group, days: boolean): string {
  const name = (key: string) => (days ? `${hourDay(key)} ${hourClock(key)}` : hourClock(key))
  return group.firstHour === group.lastHour
    ? name(group.firstHour)
    : `${name(group.firstHour)} → ${name(group.lastHour)}`
}

// One difference as the page shows it. A dash stands for a side that has nothing, and for no rule.
export type DifferenceRow = {
  path: string
  change: string
  recorded: string
  replayed: string
  rule: string
}

export function differenceRow(difference: Difference): DifferenceRow {
  return {
    path: `${difference.scope} ${difference.path}`,
    // The path says "call" already, so "call missing" reads "missing".
    change: difference.kind.startsWith('call ') ? difference.kind.slice('call '.length) : difference.kind,
    recorded: difference.recorded ?? '—',
    replayed: difference.replayed ?? '—',
    rule: difference.ruleId ?? '—',
  }
}

// The groups that the chips and the search box leave: the search looks at the reason and its kind,
// the hours, and the path and the rule of each difference.
export function filterGroups(groups: Group[], filter: GroupFilter, search: string, days: boolean): Group[] {
  const wanted = search.trim().toLowerCase()
  return groups.filter((group) => {
    if (filter !== 'all' && group.verdict !== filter) return false
    const texts = [
      group.reason,
      group.reasonKind,
      groupHours(group, days),
      ...group.differences.flatMap((difference) => [differenceRow(difference).path, difference.ruleId ?? '']),
    ]
    return texts.join(' ').toLowerCase().includes(wanted)
  })
}

// The line under the groups, like 6 groups, or 2 of 6 groups when a filter hides some.
export function groupsFooter(shown: number, all: number): string {
  return shown === all ? plural(all, 'group') : `${count(shown)} of ${plural(all, 'group')}`
}

// The title of the run ids of a group, like Run ids (5 of 1,310). The report keeps a part of them.
export function runIdsTitle(group: Group): string {
  return `Run ids (${count(group.runIds.length)} of ${count(group.runs)})`
}

// Why a group has no differences to show, as a title and one sentence. A group with differences needs none.
// The sentence says what the kind of reason means. The reason itself stands in the row of the group.
export function whyNoDifferences(group: Group, settings: Record<string, string>): { title: string; text: string } | null {
  if (group.differences.length > 0) return null
  if (group.verdict === 'couldnt') {
    const text = couldntSentence(group, settings)
    return text === null ? null : { title: 'Why the first run could not be replayed', text }
  }
  if (group.verdict === 'mismatch') {
    const text = mismatchSentence(group)
    return text === null ? null : { title: 'Why the first run is a Mismatch', text }
  }
  return null
}

function couldntSentence(group: Group, settings: Record<string, string>): string | null {
  switch (group.reasonKind) {
    case 'timeout': {
      const limit = Object.hasOwn(settings, 'runTimeLimitMs') ? ` of ${settings.runTimeLimitMs} ms` : ''
      const within = `within the run time limit${limit}`
      // The framework names the last call before the limit: "after price.quote", or "after no downstream call".
      if (group.reason === 'after no downstream call') return `No answer ${within}, before any downstream call.`
      return group.reason.startsWith('after ') ? `No answer ${group.reason} ${within}.` : `No answer ${within}.`
    }
    case 'bad input':
      return 'The recorded run could not be read, so it was not replayed.'
    case 'missing data':
      return 'The recorded run is not complete, so it was not replayed.'
    case 'out of scope':
      return 'The run is out of scope for this task handler, so it was not replayed.'
    case 'unit failed':
      return 'The replay itself failed, so the run was not compared.'
    default:
      return null
  }
}

function mismatchSentence(group: Group): string | null {
  switch (group.reasonKind) {
    case 'new-path error':
      return 'The new path failed with an error, so there is no result to compare.'
    case 'unrecorded call':
      return 'The new path made a call that was not recorded, and then failed.'
    default:
      return null
  }
}

// ---------- Rules ----------

// What the column "Runs hit" says for a rule. An approved rule shows the runs that it covered, or that it was
// never used: then it is a candidate to delete. Any other rule shows the runs that it would cover once it is approved.
export type RuleHits = {
  tone: 'count' | 'unused' | 'wouldCover'
  text: string
}

export function ruleHits(rule: Rule): RuleHits {
  if (rule.status !== 'approved') return { tone: 'wouldCover', text: `would cover ${count(rule.proposedHits)}` }
  if (rule.hits === 0) return { tone: 'unused', text: 'never used' }
  return { tone: 'count', text: count(rule.hits) }
}

// ---------- Hours ----------

// A dash stands for a time, a size or a heap that the report does not have: an hour that was already in the app
// has no time of a pull, and an hour that failed may have nothing at all.
const nothing = '—'

// One row of the table of hours, as the page writes it. `failure` says why an hour is not done.
export type HourRow = {
  key: string
  name: string
  done: boolean
  failure: string | null
  runs: string
  notAMatch: string
  sync: string
  replay: string
  raw: string
  pack: string
  peakHeap: string
}

export function hourRow(hour: ReportHour): HourRow {
  return {
    key: hour.hour,
    name: `${hourDay(hour.hour)} ${hourClock(hour.hour)}`,
    done: hour.done,
    failure: hour.done ? null : (hour.failure ?? 'no reason recorded'),
    runs: count(hour.counts.runs),
    notAMatch: count(hour.counts.runs - hour.counts.match),
    sync: hour.syncMs > 0 ? duration(hour.syncMs) : nothing,
    replay: hour.replayMs > 0 ? duration(hour.replayMs) : nothing,
    raw: hour.rawBytes > 0 ? megabytes(hour.rawBytes) : nothing,
    pack: hour.packBytes > 0 ? megabytes(hour.packBytes) : nothing,
    peakHeap: hour.peakHeapMb > 0 ? `${count(hour.peakHeapMb)} MB` : nothing,
  }
}

// The last row of the table: all hours together. The counts, the times and the sizes add up.
// The peak heap is the highest of all hours.
export type HoursTotal = Omit<HourRow, 'key' | 'done' | 'failure'> & { state: string }

export function hoursTotal(hours: ReportHour[]): HoursTotal {
  const sum = (value: (hour: ReportHour) => number) => hours.reduce((total, hour) => total + value(hour), 0)
  const failed = hours.filter((hour) => !hour.done).length
  const all = hourRow({
    hour: '',
    done: true,
    failure: null,
    counts: {
      runs: sum((hour) => hour.counts.runs),
      match: sum((hour) => hour.counts.match),
      expected: sum((hour) => hour.counts.expected),
      mismatch: sum((hour) => hour.counts.mismatch),
      couldnt: sum((hour) => hour.counts.couldnt),
    },
    syncMs: sum((hour) => hour.syncMs),
    replayMs: sum((hour) => hour.replayMs),
    rawBytes: sum((hour) => hour.rawBytes),
    packBytes: sum((hour) => hour.packBytes),
    peakHeapMb: Math.max(0, ...hours.map((hour) => hour.peakHeapMb)),
  })
  return {
    name: hourCount(hours.length),
    state: failed === 0 ? 'all done' : `${count(failed)} failed`,
    runs: all.runs,
    notAMatch: all.notAMatch,
    sync: all.sync,
    replay: all.replay,
    raw: all.raw,
    pack: all.pack,
    peakHeap: all.peakHeap,
  }
}

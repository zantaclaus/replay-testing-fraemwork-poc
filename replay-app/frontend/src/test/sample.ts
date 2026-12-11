import type {
  Group,
  Handlers,
  Image,
  Progress,
  Replay,
  ReplayStatus,
  Report,
  ReportHour,
  Rule,
  Series,
  Settings,
} from '../api.ts'
import { pricingAgentSource } from './sampleSource.ts'

// The sample data of the design, as the App's API would give it. All of it is made up.
// The replays are the seven rows of the frame "Replays" (Main.dc.html of the design files).
// The images are the five rows of the frame "New replay" (NewReplay.dc.html).
// The numbers of a replay that waits or runs are the ones of the frame "Replay" (ReplayPage.dc.html).
// The report is the one of the six frames "Report" (ReportOverview.dc.html and the five next to it).

export const sampleSettings: Settings = {
  zone: 'UTC',
  maxHours: 336,
  user: { name: 'Alex Tan' },
}

// The time of the frames: 10 Dec 2026, 10:15. The frame "New replay" starts its new replay then.
export const sampleNow = '2026-12-10T10:15:00Z'

// A digest of the design shows its two ends only, like c41a…2e9b. The middle is filled with zeros.
function pushed(repository: string, tag: string, pushedAt: string, start: string, end: string): Image {
  return {
    reference: `${repository}:${tag}`,
    repository,
    tag,
    digest: `sha256:${start}${'0'.repeat(56)}${end}`,
    pushedAt,
  }
}

// The newest image first, as the App lists them.
export const sampleImages: Image[] = [
  pushed('backend/task-service', 'main-7d3c0e5', '2026-12-10T08:42:00Z', 'c41a', '2e9b'),
  pushed('backend/task-service', 'main-a83d0e2', '2026-12-09T14:05:00Z', '41c0', '9a7e'),
  pushed('backend/notify-service', 'main-5e81c2a', '2026-12-08T13:30:00Z', 'd93b', '4c10'),
  pushed('backend/task-service', 'main-1c7b5f9', '2026-12-05T11:20:00Z', 'e58d', '07b2'),
  pushed('backend/task-service', 'main-4f2a91c', '2026-12-02T08:40:00Z', '7b1e', 'c93d'),
]

// Every image of the task service has the same three task handlers. The notify service has none.
export const sampleTaskHandlers = ['order-pricing', 'address-check', 'invoice-reminder']

export function sampleHandlers(reference: string): Handlers {
  const found = sampleImages.find((image) => image.reference === reference)
  if (found === undefined) throw new Error(`the sample data has no image ${reference}`)
  return {
    image: found.reference,
    digest: found.digest,
    handlers: found.repository === 'backend/task-service' ? sampleTaskHandlers : [],
  }
}

function image(tag: string): Replay['image'] {
  const found = sampleImages.find((sample) => sample.tag === tag)
  if (found === undefined) throw new Error(`the sample data has no image with the tag ${tag}`)
  return { repository: found.repository, tag: found.tag, digest: found.digest }
}

const images = {
  'main-7d3c0e5': image('main-7d3c0e5'),
  'main-a83d0e2': image('main-a83d0e2'),
  'main-1c7b5f9': image('main-1c7b5f9'),
  'main-4f2a91c': image('main-4f2a91c'),
}

// What a replay has before it leaves the queue.
const waiting = {
  zone: 'UTC',
  hoursSoFar: null,
  failure: null,
  startedAt: null,
  finishedAt: null,
  totals: null,
}

export const sampleReplays: Replay[] = [
  {
    ...waiting,
    id: '20261210-094500-b7d4',
    handler: 'address-check',
    image: images['main-7d3c0e5'],
    from: '2026-12-08T00:00',
    to: '2026-12-09T00:00',
    hours: 24,
    state: 'queued',
    startedBy: 'Alex Tan',
    createdAt: '2026-12-10T09:45:00Z',
  },
  {
    ...waiting,
    id: '20261210-091200-5e0a',
    handler: 'invoice-reminder',
    image: images['main-7d3c0e5'],
    from: '2026-12-03T00:00',
    to: '2026-12-05T00:00',
    hours: 48,
    state: 'pulling',
    // 28 of the 48 hours were in the App already, so 20 were missing.
    hoursSoFar: { done: 9, of: 20 },
    startedBy: 'Jo Park',
    createdAt: '2026-12-10T09:12:00Z',
    startedAt: '2026-12-10T09:12:04Z',
  },
  {
    ...waiting,
    id: '20261210-084000-c2f9',
    handler: 'order-pricing',
    image: images['main-a83d0e2'],
    from: '2026-12-01T00:00',
    to: '2026-12-02T00:00',
    hours: 24,
    state: 'replaying',
    hoursSoFar: { done: 14, of: 24 },
    startedBy: 'Sam Lee',
    createdAt: '2026-12-10T08:40:00Z',
    startedAt: '2026-12-10T08:40:03Z',
  },
  {
    ...waiting,
    id: '20261209-161000-9d3b',
    handler: 'order-pricing',
    image: images['main-a83d0e2'],
    from: '2026-12-01T00:00',
    to: '2026-12-02T00:00',
    hours: 24,
    state: 'failed',
    failure: 'A real client has no fake: PriceClient',
    startedBy: 'Alex Tan',
    createdAt: '2026-12-09T16:10:00Z',
    startedAt: '2026-12-09T16:10:02Z',
    finishedAt: '2026-12-09T16:10:41Z',
  },
  {
    ...waiting,
    id: '20261208-140500-71ac',
    handler: 'address-check',
    image: images['main-1c7b5f9'],
    from: '2026-12-05T00:00',
    to: '2026-12-06T00:00',
    hours: 24,
    state: 'done',
    startedBy: 'Jo Park',
    createdAt: '2026-12-08T14:05:00Z',
    startedAt: '2026-12-08T14:05:03Z',
    finishedAt: '2026-12-08T14:19:30Z',
    totals: { runs: 64812, match: 64790, expected: 0, mismatch: 19, couldnt: 3 },
  },
  {
    ...waiting,
    id: '20261207-101500-e4d2',
    handler: 'invoice-reminder',
    image: images['main-1c7b5f9'],
    from: '2026-12-01T00:00',
    to: '2026-12-02T00:00',
    hours: 24,
    state: 'done',
    startedBy: 'Sam Lee',
    createdAt: '2026-12-07T10:15:00Z',
    startedAt: '2026-12-07T10:15:02Z',
    finishedAt: '2026-12-07T10:21:12Z',
    totals: { runs: 8532, match: 8412, expected: 120, mismatch: 0, couldnt: 0 },
  },
  {
    ...waiting,
    id: '20261202-091500-3fa2',
    handler: 'order-pricing',
    image: images['main-4f2a91c'],
    from: '2026-12-01T00:00',
    to: '2026-12-02T00:00',
    hours: 24,
    state: 'done',
    startedBy: 'Alex Tan',
    createdAt: '2026-12-02T09:15:00Z',
    // 17 minutes from the start to the end: the frame "Report, Overview" shows a wall time of 17.0 min.
    startedAt: '2026-12-02T09:15:05Z',
    finishedAt: '2026-12-02T09:32:05Z',
    totals: { runs: 120000, match: 118240, expected: 1310, mismatch: 402, couldnt: 48 },
  },
]

const noCounts = { runs: 0, match: 0, expected: 0, mismatch: 0, couldnt: 0 }

// The frame "Replay, Pulling data": 9 of the 20 missing hours are pulled, and 28 of the 48 hours were there before.
const samplePulling: Progress = {
  hoursTotal: 48,
  hoursPulled: 37,
  hoursReplayed: 0,
  runsToReplay: null,
  runsReplayed: 0,
  soFar: noCounts,
}

// The frame "Replay, Replaying": 14 of 24 hours and 71,320 of 120,000 runs are done.
const sampleReplaying: Progress = {
  hoursTotal: 24,
  hoursPulled: 24,
  hoursReplayed: 14,
  runsToReplay: 120000,
  runsReplayed: 71320,
  soFar: { runs: 71320, match: 70281, expected: 778, mismatch: 233, couldnt: 28 },
}

// What the App answers for one replay of the list, with what the frame "Replay" shows in the state of that replay.
export function sampleStatus(id: string): ReplayStatus {
  const replay = sampleReplays.find((sample) => sample.id === id)
  if (replay === undefined) throw new Error(`the sample data has no replay ${id}`)
  return {
    replay,
    // The frame "Replay, Queued" is the second in line, and all four workers of the frame are busy.
    queue: replay.state === 'queued' ? { position: 2, workers: 4, busy: 4 } : null,
    progress: replay.state === 'pulling' ? samplePulling : replay.state === 'replaying' ? sampleReplaying : null,
    // The failed replay of the frames stopped at a check, before its first run.
    failedPartWay: replay.state === 'failed' ? false : null,
  }
}

// The replays that the frames "Replay, Queued", "Pulling data", "Replaying" and "Failed" show.
export const sampleStateIds = {
  queued: '20261210-094500-b7d4',
  pulling: '20261210-091200-5e0a',
  replaying: '20261210-084000-c2f9',
  failed: '20261209-161000-9d3b',
} as const

// The replay that the frame "New replay, from Replay again" starts from.
export const sampleAgainId = '20261202-091500-3fa2'

// The replay whose report the frames "Report" show: 24 hours of order-pricing, done.
export const sampleDoneId = '20261202-091500-3fa2'

// The 24 hours of the frame "Report, Hours", one row for each hour of 1 Dec 2026: the recorded runs,
// then the runs that are an Expected difference, a Mismatch and a Couldn't replay (the bars of the frame
// "Report, Overview"), the pull in seconds, the replay in minutes, the raw and the packed data in MB,
// and the peak heap in MB.
const sampleHourRows: number[][] = [
  [4493, 49, 0, 0, 56.9, 1.8, 249.4, 52.9, 677],
  [5145, 57, 0, 2, 62.8, 2.1, 285.6, 60.6, 733],
  [5622, 62, 2, 1, 56.6, 2.0, 312.0, 66.2, 620],
  [5797, 63, 0, 0, 61.1, 2.1, 321.8, 68.3, 678],
  [5622, 61, 0, 0, 64.3, 2.2, 312.0, 66.2, 732],
  [5145, 60, 2, 1, 55.0, 1.9, 285.6, 60.6, 619],
  [4493, 49, 0, 0, 57.0, 1.8, 249.4, 52.9, 679],
  [3841, 42, 0, 0, 58.6, 1.8, 213.2, 45.2, 731],
  [3363, 37, 12, 0, 49.3, 1.5, 186.7, 39.6, 619],
  [3188, 34, 10, 1, 52.9, 1.6, 176.9, 37.5, 680],
  [5392, 59, 14, 0, 63.5, 2.1, 299.3, 63.5, 731],
  [5870, 66, 47, 0, 57.3, 2.0, 325.8, 69.1, 618],
  [6522, 71, 49, 1, 63.7, 2.2, 362.0, 76.8, 681],
  [7174, 80, 87, 12, 69.2, 2.5, 398.2, 84.5, 730],
  [7651, 84, 99, 9, 62.9, 2.3, 424.7, 90.1, 618],
  [7826, 87, 19, 10, 67.9, 2.5, 434.4, 92.2, 682],
  [5622, 58, 18, 0, 64.2, 2.2, 312.0, 66.2, 730],
  [5145, 56, 18, 2, 54.9, 1.9, 285.6, 60.6, 617],
  [4493, 48, 13, 0, 57.3, 1.9, 249.4, 52.9, 683],
  [3841, 42, 10, 0, 58.4, 1.8, 213.2, 45.2, 729],
  [3363, 34, 2, 4, 49.1, 1.5, 186.7, 39.6, 617],
  [3188, 32, 0, 5, 53.2, 1.6, 176.9, 37.5, 684],
  [3363, 37, 0, 0, 56.9, 1.7, 186.7, 39.6, 728],
  [3841, 42, 0, 0, 50.6, 1.6, 213.2, 45.2, 616],
]

const megabyte = 1024 * 1024

const sampleHours: ReportHour[] = sampleHourRows.map(
  ([runs, expected, mismatch, couldnt, syncSeconds, replayMinutes, rawMb, packMb, peakHeapMb], index) => ({
    hour: `20261201${String(index).padStart(2, '0')}`,
    done: true,
    failure: null,
    counts: { runs, match: runs - expected - mismatch - couldnt, expected, mismatch, couldnt },
    syncMs: Math.round(syncSeconds * 1000),
    replayMs: Math.round(replayMinutes * 60_000),
    rawBytes: Math.round(rawMb * megabyte),
    packBytes: Math.round(packMb * megabyte),
    peakHeapMb,
  }),
)

// The six groups of the frame "Report, Not a Match". A value shows only for a field on the allowlist:
// the status of a line is on it, the time and the total of a line are not.
const sampleGroups: Group[] = [
  {
    verdict: 'expected',
    reasonKind: 'approved rules',
    reason: 'ignore-priced-at',
    runs: 1310,
    firstHour: '2026120100',
    lastHour: '2026120123',
    differences: [
      {
        scope: 'state',
        path: '/lines/0/pricedAt',
        kind: 'changed',
        recorded: 'string(20)',
        replayed: 'string(20)',
        ruleId: 'ignore-priced-at',
      },
    ],
    runIds: ['run-48200117', 'run-48200342', 'run-48200518', 'run-48200764', 'run-48200903'],
  },
  {
    verdict: 'mismatch',
    reasonKind: 'difference',
    reason: 'state /lines/*/status changed',
    runs: 310,
    firstHour: '2026120108',
    lastHour: '2026120119',
    differences: [
      {
        scope: 'state',
        path: '/lines/0/status',
        kind: 'changed',
        recorded: '"PRICED"',
        replayed: '"REJECTED"',
        ruleId: null,
      },
    ],
    runIds: ['run-48213907', 'run-48213944', 'run-48214102', 'run-48214356', 'run-48214871'],
  },
  {
    verdict: 'mismatch',
    reasonKind: 'difference',
    reason: 'call price.quote missing',
    runs: 64,
    firstHour: '2026120113',
    lastHour: '2026120114',
    differences: [
      { scope: 'call', path: 'price.quote', kind: 'call missing', recorded: 'object(3)', replayed: null, ruleId: null },
    ],
    runIds: ['run-48231055', 'run-48231190', 'run-48231402', 'run-48231577', 'run-48231806'],
  },
  {
    verdict: 'couldnt',
    reasonKind: 'timeout',
    reason: 'after price.quote',
    runs: 30,
    firstHour: '2026120113',
    lastHour: '2026120115',
    differences: [],
    runIds: ['run-48232211', 'run-48232468', 'run-48232730', 'run-48233015', 'run-48233342'],
  },
  {
    verdict: 'mismatch',
    reasonKind: 'difference',
    reason: 'state /lines/*/total changed',
    runs: 28,
    firstHour: '2026120102',
    lastHour: '2026120120',
    differences: [
      { scope: 'state', path: '/lines/0/total', kind: 'changed', recorded: 'decimal', replayed: 'decimal', ruleId: null },
    ],
    runIds: ['run-48202240', 'run-48205118', 'run-48209933', 'run-48217406', 'run-48228751'],
  },
  {
    verdict: 'couldnt',
    reasonKind: 'bad input',
    reason: 'unreadable recorded run',
    runs: 18,
    firstHour: '2026120101',
    lastHour: '2026120121',
    differences: [],
    runIds: ['run-48201377', 'run-48202951', 'run-48207624', 'run-48219088', 'run-48236410'],
  },
]

// The three rules of the frame "Report, Rules".
const sampleRules: Rule[] = [
  {
    id: 'ignore-priced-at',
    kind: 'ignore',
    status: 'approved',
    pattern: 'state:/lines/*/pricedAt',
    reason: 'The new path writes the time of the replay',
    hits: 1310,
    proposedHits: 0,
  },
  {
    id: 'mask-trace-id',
    kind: 'masked value',
    status: 'approved',
    pattern: 'call:price.quote:request/traceId',
    reason: 'A new id for every call',
    hits: 0,
    proposedHits: 0,
  },
  {
    id: 'expected-rounding',
    kind: 'expected difference',
    status: 'proposed',
    pattern: 'state:/lines/*/total',
    reason: 'The new path rounds half up',
    hits: 0,
    proposedHits: 28,
  },
]

// The four charts of the frame "Report, Resources": MB over the 17 minutes of the replay.
// Each one is drawn by the same formula as in the frame, with a sample about every 10 or 5 seconds.
const sampleMinutes = 17

function sampled(
  key: string,
  title: string,
  samples: number,
  valueAt: (minute: number) => number,
  fixed: [number, number][],
): Series {
  const values = Array.from({ length: samples }, (_, index) => valueAt((index / (samples - 1)) * sampleMinutes))
  for (const [index, value] of fixed) values[index] = value
  return {
    key,
    title,
    unit: 'MB',
    peak: Math.max(...values),
    // The framework takes three sampling intervals without a sample as a gap.
    gapSeconds: ((sampleMinutes * 60) / (samples - 1)) * 3,
    points: values.map((value, index) => ({ t: (index / (samples - 1)) * sampleMinutes * 60, v: value })),
  }
}

const sampleResources: Series[] = [
  sampled(
    'processMb',
    'Process memory of all JVMs',
    103,
    (minute) =>
      Math.min(
        4030,
        minute < 2 ? 3950 * Math.pow(minute / 2, 0.8) : 3900 + 70 * Math.sin(minute * 2.3) + 45 * Math.sin(minute * 5.1),
      ),
    [
      [27, 4045],
      [102, 3814],
    ],
  ),
  sampled(
    'schedulerHeapMb',
    'Heap of the scheduler',
    103,
    (minute) => Math.min(196, 122 + 70 * Math.sqrt((minute % 2.2) / 2.2) + 4 * Math.sin(minute * 7)),
    [
      [93, 198],
      [102, 174],
    ],
  ),
  sampled(
    'workerHeapMb',
    'Largest heap of a worker',
    205,
    (minute) => Math.min(712, 290 + 420 * Math.pow((minute % 1.4) / 1.4, 1.6)),
    [
      [41, 722],
      [204, 633],
    ],
  ),
  sampled('diskMb', 'Disk under the data root', 103, (minute) => 20 + 1460 * (minute / sampleMinutes), []),
]

// The report of the frames "Report": 120,000 recorded runs of 24 hours, 1,760 of them not a Match.
const sampleDoneReport: Report = {
  totals: { runs: 120000, match: 118240, expected: 1310, mismatch: 402, couldnt: 48 },
  groups: sampleGroups,
  rules: sampleRules,
  hours: sampleHours,
  // The frame "Report, Coverage": 13 of the 15 lines with code are fully run, in one source file with 3 classes.
  coverage: {
    verdict: 'no verdict',
    why: ['the window is 1 full days, at least 3 are needed'],
    measured: true,
    classes: 3,
    lines: 15,
    coveredLines: 13,
    gapCount: 2,
    gaps: [
      {
        className: 'replay.fixture.PricingHandler',
        sourceFile: 'PricingAgent.scala',
        line: 84,
        kind: 'never run',
      },
      {
        className: 'replay.fixture.PricingOutputMapper',
        sourceFile: 'PricingAgent.scala',
        line: 94,
        kind: 'partly run',
      },
    ],
    files: [
      {
        path: 'replay/fixture/PricingAgent.scala',
        covered: [65, 73, 74, 75, 76, 78, 80, 81, 82, 83, 91, 92, 93],
        partlyRun: [94],
        neverRun: [84],
        source: pricingAgentSource,
      },
    ],
  },
  resources: sampleResources,
  // The pulls and the replays of the 24 hours add up to 23.4 min and 46.6 min, as the frames show.
  timings: {
    wallMs: sampleMinutes * 60_000,
    syncMs: sampleHours.reduce((sum, hour) => sum + hour.syncMs, 0),
    replayMs: sampleHours.reduce((sum, hour) => sum + hour.replayMs, 0),
  },
  settings: {
    'jvm.heapMb': '1024',
    runTimeLimitMs: '5000',
    'source.kind': 'synthetic',
    'store.retain': 'window',
    'sync.batchSize': '5000',
    'warehouse.maxConcurrentQueries': '4',
    workers: '4',
  },
  page: `/api/replays/${sampleDoneId}/report.html`,
}

// What the App answers for the report of a replay. The frames show the report of one replay only.
export function sampleReport(id: string): Report {
  if (id !== sampleDoneId) throw new Error(`the sample data has no report of the replay ${id}`)
  return sampleDoneReport
}

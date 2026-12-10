import type { Handlers, Image, Replay, ReplayStatus, Settings } from '../api.ts'

// The sample data of the design, as the App's API would give it. All of it is made up.
// The replays are the seven rows of the frame "Replays" (Main.dc.html of the design files).
// The images are the five rows of the frame "New replay" (NewReplay.dc.html).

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
    startedAt: '2026-12-02T09:15:05Z',
    finishedAt: '2026-12-02T09:32:10Z',
    totals: { runs: 120000, match: 118240, expected: 1310, mismatch: 402, couldnt: 48 },
  },
]

// What the App answers for one replay of the list. The page New replay reads only the replay itself from it.
export function sampleStatus(id: string): ReplayStatus {
  const replay = sampleReplays.find((sample) => sample.id === id)
  if (replay === undefined) throw new Error(`the sample data has no replay ${id}`)
  return { replay, ahead: null, progress: null, report: null }
}

// The replay that the frame "New replay, from Replay again" starts from.
export const sampleAgainId = '20261202-091500-3fa2'

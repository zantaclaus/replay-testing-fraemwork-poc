import type { Replay, Settings } from '../api.ts'

// The sample data of the design, as the App's API would give it. All of it is made up.
// The replays are the seven rows of the frame "Replays" (Main.dc.html of the design files).

export const sampleSettings: Settings = {
  zone: 'UTC',
  maxHours: 336,
  user: { name: 'Alex Tan' },
}

// A digest of the design shows its two ends only, like c41a…2e9b. The middle is filled with zeros.
function image(tag: string, start: string, end: string): Replay['image'] {
  return { repository: 'backend/task-service', tag, digest: `sha256:${start}${'0'.repeat(56)}${end}` }
}

const images = {
  'main-7d3c0e5': image('main-7d3c0e5', 'c41a', '2e9b'),
  'main-a83d0e2': image('main-a83d0e2', '41c0', '9a7e'),
  'main-1c7b5f9': image('main-1c7b5f9', 'e58d', '07b2'),
  'main-4f2a91c': image('main-4f2a91c', '7b1e', 'c93d'),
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

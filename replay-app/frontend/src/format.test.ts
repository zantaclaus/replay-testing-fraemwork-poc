import { describe, expect, it } from 'vitest'
import {
  digestEnds,
  fullTime,
  hourCount,
  initials,
  percent,
  rangeTime,
  share,
  shortDigest,
  shortRange,
  shortTime,
  verdictWord,
} from './format.ts'

describe('rangeTime', () => {
  it('shows a time of a time range with its year, as it is', () => {
    expect(rangeTime('2026-12-01T00:00')).toBe('1 Dec 2026, 00:00')
    expect(rangeTime('2026-09-30T23:00')).toBe('30 Sep 2026, 23:00')
  })
})

describe('share', () => {
  it('shows a share with two digits after the point', () => {
    expect(share(70281, 71320)).toBe('98.54%')
    expect(share(778, 71320)).toBe('1.09%')
    expect(share(233, 71320)).toBe('0.33%')
    expect(share(5, 5)).toBe('100.00%')
  })

  it('gives a share under 0.1% one more digit, so that a few runs still show', () => {
    expect(share(28, 71320)).toBe('0.039%')
    expect(share(1, 1000)).toBe('0.10%')
    expect(share(1, 2000)).toBe('0.050%')
  })

  it('is plain 0% for no runs', () => {
    expect(share(0, 71320)).toBe('0%')
    expect(share(0, 0)).toBe('0%')
  })

  it('takes a share that is a part of 1 already', () => {
    expect(share(0.052, 1)).toBe('5.20%')
  })
})

describe('hourCount', () => {
  it('says hour for one and hours for the rest', () => {
    expect(hourCount(1)).toBe('1 hour')
    expect(hourCount(24)).toBe('24 hours')
    expect(hourCount(0)).toBe('0 hours')
  })
})

describe('fullTime', () => {
  it('shows an instant with its year in the named time zone', () => {
    expect(fullTime('2026-12-10T08:42:00Z', 'UTC')).toBe('10 Dec 2026, 08:42')
    expect(fullTime('2026-12-31T20:30:00Z', 'Asia/Bangkok')).toBe('1 Jan 2027, 03:30')
  })

  it('uses the time zone of the reader when none is named', () => {
    // The specs run in UTC: see vite.config.ts.
    expect(fullTime('2026-12-02T08:40:00Z')).toBe('2 Dec 2026, 08:40')
  })
})

describe('shortDigest', () => {
  it('keeps the name of the hash and the two ends of the digest', () => {
    expect(shortDigest(`sha256:c41a${'0'.repeat(56)}2e9b`)).toBe('sha256:c41a…2e9b')
  })

  it('cuts a digest without the name of its hash the same way', () => {
    expect(shortDigest(`c41a${'0'.repeat(56)}2e9b`)).toBe('c41a…2e9b')
  })
})

describe('shortRange', () => {
  it('shows both ends of a time range without the year', () => {
    expect(shortRange('2026-12-08T00:00', '2026-12-09T00:00')).toBe('8 Dec 00:00 – 9 Dec 00:00')
    expect(shortRange('2026-09-30T23:00', '2026-10-01T05:00')).toBe('30 Sep 23:00 – 1 Oct 05:00')
  })
})

describe('shortTime', () => {
  it('shows an instant in the named time zone', () => {
    expect(shortTime('2026-12-10T09:45:00Z', 'UTC')).toBe('10 Dec, 09:45')
    expect(shortTime('2026-12-10T09:45:00Z', 'Asia/Bangkok')).toBe('10 Dec, 16:45')
    expect(shortTime('2026-12-10T20:30:00Z', 'Asia/Bangkok')).toBe('11 Dec, 03:30')
  })

  it('writes midnight as 00, and September as Sep', () => {
    expect(shortTime('2026-12-11T00:05:00Z', 'UTC')).toBe('11 Dec, 00:05')
    expect(shortTime('2026-09-02T07:00:00Z', 'UTC')).toBe('2 Sep, 07:00')
  })

  it('uses the time zone of the reader when none is named', () => {
    // The specs run in UTC: see vite.config.ts.
    expect(shortTime('2026-12-10T09:45:00Z')).toBe('10 Dec, 09:45')
  })
})

describe('digestEnds', () => {
  it('keeps the first four and the last four digits', () => {
    expect(digestEnds(`sha256:c41a${'0'.repeat(56)}2e9b`)).toBe('c41a…2e9b')
    expect(digestEnds(`c41a${'0'.repeat(56)}2e9b`)).toBe('c41a…2e9b')
  })

  it('shows a digest whole when it is too short to cut', () => {
    expect(digestEnds('sha256:c41a2e9b')).toBe('c41a2e9b')
  })
})

describe('initials', () => {
  it('takes the first letter of the first and of the last word', () => {
    expect(initials('Alex Tan')).toBe('AT')
    expect(initials('Demo User')).toBe('DU')
    expect(initials('mary ann lee')).toBe('ML')
    expect(initials('  Jo   Park ')).toBe('JP')
  })

  it('takes one letter of a name of one word, and none of an empty name', () => {
    expect(initials('alex')).toBe('A')
    expect(initials('')).toBe('')
  })
})

describe('percent', () => {
  it('rounds to a whole number', () => {
    expect(percent(9, 20)).toBe(45)
    expect(percent(14, 24)).toBe(58)
  })

  it('stays between 0 and 100, also when there is nothing to do', () => {
    expect(percent(0, 0)).toBe(0)
    expect(percent(5, 4)).toBe(100)
    expect(percent(-1, 4)).toBe(0)
  })
})

describe('verdictWord', () => {
  it('gives the fixed word of a verdict', () => {
    expect(verdictWord('match')).toBe('Match')
    expect(verdictWord('expected')).toBe('Expected difference')
    expect(verdictWord('mismatch')).toBe('Mismatch')
    expect(verdictWord('couldnt')).toBe("Couldn't replay")
  })

  it('shows a name that it does not know as it is', () => {
    expect(verdictWord('skipped')).toBe('skipped')
    expect(verdictWord('constructor')).toBe('constructor')
  })
})

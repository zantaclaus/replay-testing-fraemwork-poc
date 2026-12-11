import { describe, expect, it } from 'vitest'
import {
  chartTime,
  compact,
  digestEnds,
  duration,
  fullTime,
  hourClock,
  hourCount,
  hourDay,
  hourKey,
  initials,
  megabytes,
  percent,
  piecesAfter,
  plural,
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

describe('plural', () => {
  it('says the word as it is for one, and with an s for the rest', () => {
    expect(plural(1, 'run')).toBe('1 run')
    expect(plural(0, 'run')).toBe('0 runs')
    expect(plural(2, 'group')).toBe('2 groups')
  })

  it('writes a large count with commas', () => {
    expect(plural(120000, 'run')).toBe('120,000 runs')
  })
})

describe('compact', () => {
  it('writes a count under 100,000 in full', () => {
    expect(compact(0)).toBe('0')
    expect(compact(64812)).toBe('64,812')
    expect(compact(99999)).toBe('99,999')
  })

  it('writes a count from 100,000 in thousands', () => {
    expect(compact(100000)).toBe('100K')
    expect(compact(120000)).toBe('120K')
    expect(compact(999499)).toBe('999K')
  })

  it('writes a count that would read 1000K in millions', () => {
    expect(compact(999500)).toBe('1.00M')
    expect(compact(1500000)).toBe('1.50M')
    expect(compact(12345678)).toBe('12.35M')
  })
})

describe('duration', () => {
  it('writes a time under 90 seconds in seconds', () => {
    expect(duration(56900)).toBe('56.9 s')
    expect(duration(89999)).toBe('90.0 s')
    expect(duration(400)).toBe('0.4 s')
  })

  it('writes a time from 90 seconds in minutes', () => {
    expect(duration(90000)).toBe('1.5 min')
    expect(duration(1020000)).toBe('17.0 min')
    expect(duration(1403600)).toBe('23.4 min')
  })

  it('writes a time from one hour in hours', () => {
    expect(duration(3600000)).toBe('1.0 h')
    expect(duration(9000000)).toBe('2.5 h')
  })
})

describe('piecesAfter', () => {
  it('cuts a name after each separator, and keeps the separator with the piece before it', () => {
    expect(piecesAfter('replay.fixture.PricingAgent', '.')).toEqual(['replay.', 'fixture.', 'PricingAgent'])
    expect(piecesAfter('replay/fixture/PricingAgent.scala', '/')).toEqual(['replay/', 'fixture/', 'PricingAgent.scala'])
    expect(piecesAfter('PricingAgent.scala:84', '.')).toEqual(['PricingAgent.', 'scala:84'])
  })

  it('cuts after any of several separators', () => {
    expect(piecesAfter('state:/lines/*/pricedAt', '/:')).toEqual(['state:', '/', 'lines/', '*/', 'pricedAt'])
    expect(piecesAfter('call:price.quote:request/traceId', '/:')).toEqual(['call:', 'price.quote:', 'request/', 'traceId'])
  })

  it('gives a name without a separator in one piece, and no piece for no name', () => {
    expect(piecesAfter('UTC', '/')).toEqual(['UTC'])
    expect(piecesAfter('replay.fixture', '/')).toEqual(['replay.fixture'])
    expect(piecesAfter('', '/')).toEqual([])
  })

  it('has no empty piece when the name starts or ends with a separator', () => {
    expect(piecesAfter('replay.fixture.', '.')).toEqual(['replay.', 'fixture.'])
    expect(piecesAfter('/lines', '/')).toEqual(['/', 'lines'])
    expect(piecesAfter('..', '.')).toEqual(['.', '.'])
  })

  it('gives the whole name back when its pieces are put together', () => {
    for (const name of ['', 'a', '/', 'a/b', 'a//b/', 'state:/lines/*/pricedAt', 'America/Argentina/ComodRivadavia']) {
      expect(piecesAfter(name, '/:').join('')).toBe(name)
    }
  })
})

describe('megabytes', () => {
  it('writes a size in MB with one digit after the point, as the frame "Report, Hours" does', () => {
    // 249.4 MB and 52.9 MB are the first row of the frame, 6,660.7 MB is its last row.
    expect(megabytes(261_514_854)).toBe('249.4 MB')
    expect(megabytes(55_469_671)).toBe('52.9 MB')
    expect(megabytes(6_984_256_717)).toBe('6,660.7 MB')
  })

  it('counts 1024 times 1024 bytes as one MB, and keeps the digit when it is zero', () => {
    expect(megabytes(1024 * 1024)).toBe('1.0 MB')
    expect(megabytes(312 * 1024 * 1024)).toBe('312.0 MB')
    expect(megabytes(0)).toBe('0.0 MB')
  })
})

describe('chartTime', () => {
  it('writes a time under a chart in minutes and seconds, as the frame "Report, Resources" does', () => {
    expect(chartTime(0)).toBe('0:00')
    expect(chartTime(300)).toBe('5:00')
    expect(chartTime(600)).toBe('10:00')
    expect(chartTime(900)).toBe('15:00')
  })

  it('keeps two digits for the seconds', () => {
    expect(chartTime(5)).toBe('0:05')
    expect(chartTime(90)).toBe('1:30')
  })

  it('writes the hours of a time from one hour', () => {
    expect(chartTime(3600)).toBe('1:00:00')
    expect(chartTime(5400)).toBe('1:30:00')
    expect(chartTime(43_200)).toBe('12:00:00')
  })
})

describe('an hour as the framework writes it', () => {
  it('is shown with its day and its year', () => {
    expect(hourKey('2026120100')).toBe('1 Dec 2026, 00:00')
    expect(hourKey('2026093023')).toBe('30 Sep 2026, 23:00')
  })

  it('gives its time of day', () => {
    expect(hourClock('2026120100')).toBe('00:00')
    expect(hourClock('2026120114')).toBe('14:00')
  })

  it('gives its day, also when the key is a day only', () => {
    expect(hourDay('2026120114')).toBe('1 Dec')
    expect(hourDay('20260930')).toBe('30 Sep')
  })
})

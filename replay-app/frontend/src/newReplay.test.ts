import { describe, expect, it } from 'vitest'
import { dayHours, fieldsOf, hintOf, matchesSearch, noRange, rangeOf, readyHint, zoneNow } from './newReplay.ts'
import { sampleImages, sampleTaskHandlers } from './test/sample.ts'

describe('dayHours', () => {
  it('offers the 24 hours of a day, from 00 to 23', () => {
    expect(dayHours).toHaveLength(24)
    expect(dayHours.slice(0, 3)).toEqual(['00', '01', '02'])
    expect(dayHours[23]).toBe('23')
  })
})

describe('rangeOf', () => {
  it('gives nothing until all four fields are set', () => {
    expect(rangeOf(noRange)).toBeNull()
    expect(rangeOf({ startDate: '2026-12-01', startHour: '00', endDate: '2026-12-02', endHour: '' })).toBeNull()
    expect(rangeOf({ startDate: '', startHour: '00', endDate: '2026-12-02', endHour: '00' })).toBeNull()
  })

  it('gives the two ends as the App takes them, and the hours between them', () => {
    expect(rangeOf({ startDate: '2026-12-01', startHour: '00', endDate: '2026-12-02', endHour: '00' })).toEqual({
      from: '2026-12-01T00:00',
      to: '2026-12-02T00:00',
      hours: 24,
    })
    expect(rangeOf({ startDate: '2026-11-30', startHour: '22', endDate: '2026-12-01', endHour: '03' })?.hours).toBe(5)
    expect(rangeOf({ startDate: '2026-12-01', startHour: '09', endDate: '2026-12-01', endHour: '10' })?.hours).toBe(1)
  })

  it('counts no hours, or less than none, when the end is not after the start', () => {
    expect(rangeOf({ startDate: '2026-12-03', startHour: '06', endDate: '2026-12-03', endHour: '06' })?.hours).toBe(0)
    expect(rangeOf({ startDate: '2026-12-03', startHour: '06', endDate: '2026-12-02', endHour: '06' })?.hours).toBe(-24)
  })

  it('gives nothing for a date that is no date', () => {
    expect(rangeOf({ startDate: 'soon', startHour: '00', endDate: '2026-12-02', endHour: '00' })).toBeNull()
  })
})

describe('fieldsOf', () => {
  it('gives the four fields of a time range of the App', () => {
    const fields = fieldsOf('2026-12-01T00:00', '2026-12-02T13:00')
    expect(fields).toEqual({ startDate: '2026-12-01', startHour: '00', endDate: '2026-12-02', endHour: '13' })
    expect(rangeOf(fields)).toEqual({ from: '2026-12-01T00:00', to: '2026-12-02T13:00', hours: 37 })
  })
})

describe('zoneNow', () => {
  it('gives the day and the current hour of a time zone', () => {
    const now = new Date('2026-12-10T18:15:42Z')
    expect(zoneNow('UTC', now)).toEqual({ today: '2026-12-10', currentHour: '2026-12-10T18:00' })
    expect(zoneNow('Asia/Bangkok', now)).toEqual({ today: '2026-12-11', currentHour: '2026-12-11T01:00' })
    expect(zoneNow('America/New_York', now)).toEqual({ today: '2026-12-10', currentHour: '2026-12-10T13:00' })
  })

  it('writes midnight as hour 00', () => {
    expect(zoneNow('UTC', new Date('2026-12-10T00:59:59Z'))?.currentHour).toBe('2026-12-10T00:00')
  })

  it('gives nothing for a zone that the browser does not know', () => {
    expect(zoneNow('Nowhere/At_All', new Date('2026-12-10T18:15:42Z'))).toBeNull()
  })
})

describe('matchesSearch', () => {
  const [newest, , notify] = sampleImages

  it('shows every image for an empty search', () => {
    expect(sampleImages.every((image) => matchesSearch(image, ''))).toBe(true)
    expect(matchesSearch(newest, '   ')).toBe(true)
  })

  it('finds an image by a part of its name, its tag or its digest', () => {
    expect(sampleImages.filter((image) => matchesSearch(image, 'notify'))).toEqual([notify])
    expect(sampleImages.filter((image) => matchesSearch(image, '7d3c'))).toEqual([newest])
    expect(sampleImages.filter((image) => matchesSearch(image, 'sha256:c41a'))).toEqual([newest])
    expect(sampleImages.filter((image) => matchesSearch(image, '2e9b'))).toEqual([newest])
  })

  it('does not look at capital letters, or at spaces around the text', () => {
    expect(matchesSearch(notify, ' NOTIFY-Service ')).toBe(true)
  })

  it('finds a name and a tag that are written one after the other', () => {
    expect(matchesSearch(newest, 'task-service main-7d3c0e5')).toBe(true)
  })

  it('shows no image for a text that is in none', () => {
    expect(sampleImages.some((image) => matchesSearch(image, 'zzz'))).toBe(false)
  })
})

describe('hintOf', () => {
  const day = { from: '2026-12-01T00:00', to: '2026-12-02T00:00', hours: 24 }
  const ready = {
    imagePicked: true,
    handlers: sampleTaskHandlers,
    handler: 'order-pricing',
    range: day,
    maxHours: 336,
    currentHour: '2026-12-10T10:00',
  }

  it('says that the form is ready when nothing is missing', () => {
    expect(hintOf(ready)).toBe(readyHint)
    expect(readyHint).toBe('Ready to start.')
  })

  it('names the first thing that is missing, in the order of the steps', () => {
    expect(hintOf({ ...ready, imagePicked: false, handlers: undefined, handler: null, range: null })).toBe('Pick an image.')
    expect(hintOf({ ...ready, handler: null, range: null })).toBe('Pick a task handler.')
    expect(hintOf({ ...ready, range: null })).toBe('Set a start and an end.')
  })

  it('asks for an image first, also when a task handler and a time range are kept', () => {
    expect(hintOf({ ...ready, imagePicked: false, handlers: undefined })).toBe('Pick an image.')
  })

  it('says so when the image has no task handler', () => {
    expect(hintOf({ ...ready, handlers: [], handler: null })).toBe('This image has no task handler.')
    expect(hintOf({ ...ready, handlers: [], handler: 'order-pricing' })).toBe('This image has no task handler.')
  })

  it('asks for a task handler while the App looks for them, and when the kept one is not in the image', () => {
    expect(hintOf({ ...ready, handlers: undefined })).toBe('Pick a task handler.')
    expect(hintOf({ ...ready, handler: 'stock-sync' })).toBe('Pick a task handler.')
  })

  it('wants the end after the start', () => {
    expect(hintOf({ ...ready, range: { ...day, to: day.from, hours: 0 } })).toBe('The end must be after the start.')
    expect(hintOf({ ...ready, range: { from: day.to, to: day.from, hours: -24 } })).toBe(
      'The end must be after the start.',
    )
  })

  it('takes 14 days, and no hour more', () => {
    const longest = { from: '2026-11-20T00:00', to: '2026-12-04T00:00', hours: 336 }
    expect(hintOf({ ...ready, range: longest })).toBe(readyHint)
    expect(hintOf({ ...ready, range: { ...longest, to: '2026-12-04T01:00', hours: 337 } })).toBe(
      'The time range can be 14 days at most.',
    )
  })

  it('takes a time range that ends at the current hour, and none that ends after it', () => {
    expect(hintOf({ ...ready, range: { from: '2026-12-10T09:00', to: '2026-12-10T10:00', hours: 1 } })).toBe(readyHint)
    expect(hintOf({ ...ready, range: { from: '2026-12-10T09:00', to: '2026-12-10T11:00', hours: 2 } })).toBe(
      'The time range must end before the current hour.',
    )
  })

  it('leaves the two rules of the App to the App while the settings are not known', () => {
    const late = { from: '2026-12-01T00:00', to: '2027-01-01T00:00', hours: 744 }
    expect(hintOf({ ...ready, range: late, maxHours: undefined, currentHour: undefined })).toBe(readyHint)
  })
})

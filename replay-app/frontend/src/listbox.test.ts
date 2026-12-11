import { describe, expect, it } from 'vitest'
import { optionForKey, scrollToShow, tabStop } from './listbox.ts'

describe('optionForKey', () => {
  it('goes one option down or up with the arrow keys', () => {
    expect(optionForKey(1, 5, 'ArrowDown')).toBe(2)
    expect(optionForKey(1, 5, 'ArrowUp')).toBe(0)
  })

  it('stops at the two ends of the list', () => {
    expect(optionForKey(4, 5, 'ArrowDown')).toBe(4)
    expect(optionForKey(0, 5, 'ArrowUp')).toBe(0)
  })

  it('goes to the first and the last option with Home and End', () => {
    expect(optionForKey(3, 5, 'Home')).toBe(0)
    expect(optionForKey(1, 5, 'End')).toBe(4)
  })

  it('starts at the first option going down and at the last going up, when no option is picked', () => {
    expect(optionForKey(-1, 5, 'ArrowDown')).toBe(0)
    expect(optionForKey(-1, 5, 'ArrowUp')).toBe(4)
  })

  it('moves nowhere for any other key, and in a list with no option', () => {
    expect(optionForKey(1, 5, 'Enter')).toBeNull()
    expect(optionForKey(1, 5, 'a')).toBeNull()
    expect(optionForKey(1, 5, 'ArrowRight')).toBeNull()
    expect(optionForKey(-1, 0, 'ArrowDown')).toBeNull()
    expect(optionForKey(-1, 0, 'Home')).toBeNull()
  })
})

describe('tabStop', () => {
  it('is the picked option, or the first one when none is picked', () => {
    expect(tabStop(3)).toBe(3)
    expect(tabStop(0)).toBe(0)
    expect(tabStop(-1)).toBe(0)
  })
})

describe('scrollToShow', () => {
  // A list that shows 100px, with options of 40px.
  it('does not move the list when the option shows whole, with its room', () => {
    expect(scrollToShow(0, 100, 3, 43, 3)).toBe(0)
    expect(scrollToShow(50, 100, 60, 100, 3)).toBe(50)
  })

  it('scrolls up to an option above the part that shows, and leaves room over it', () => {
    expect(scrollToShow(200, 100, 120, 160, 3)).toBe(117)
    expect(scrollToShow(121, 100, 120, 160, 3)).toBe(117)
  })

  it('scrolls down to an option under the part that shows, and leaves room under it', () => {
    expect(scrollToShow(0, 100, 120, 160, 3)).toBe(63)
    expect(scrollToShow(50, 100, 120, 160, 3)).toBe(63)
  })

  it('makes the room for the ring also when the option itself shows whole', () => {
    // The option shows from 120 to 160. The list shows from 118, so only 2px are free over the option.
    expect(scrollToShow(118, 100, 120, 160, 3)).toBe(117)
    // The list shows down to 162, so only 2px are free under the option.
    expect(scrollToShow(62, 100, 120, 160, 3)).toBe(63)
  })

  it('never scrolls above the top of the list', () => {
    expect(scrollToShow(30, 100, 2, 42, 3)).toBe(0)
  })
})

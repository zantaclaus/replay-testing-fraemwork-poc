// A list in which one option is picked, like the files and the gaps of the tab Coverage. The Tab key reaches
// the picked option only, and these keys move from there, so that a long list is one stop for the keyboard.

// The option that a key moves to. The arrow keys go one option down or up and stop at the two ends.
// Home and End go to the first and the last option. Any other key moves nowhere.
// `at` is the picked option, or -1 when none is picked.
export function optionForKey(at: number, length: number, key: string): number | null {
  if (length === 0) return null
  switch (key) {
    case 'ArrowDown':
      return Math.min(at + 1, length - 1)
    case 'ArrowUp':
      return at < 0 ? length - 1 : Math.max(at - 1, 0)
    case 'Home':
      return 0
    case 'End':
      return length - 1
    default:
      return null
  }
}

// The option that the Tab key reaches: the picked one, or the first when none is picked.
export function tabStop(at: number): number {
  return Math.max(at, 0)
}

// How far a list is scrolled, so that one of its options shows whole with a little room around it for the ring
// of the keyboard. `top` and `bottom` are the two edges of the option, measured down the whole list.
// The list moves only when it has to.
export function scrollToShow(scrolled: number, height: number, top: number, bottom: number, room: number): number {
  if (top - room < scrolled) return Math.max(0, top - room)
  if (bottom + room > scrolled + height) return bottom + room - height
  return scrolled
}

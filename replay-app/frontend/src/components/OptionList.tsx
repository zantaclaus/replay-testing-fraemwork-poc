import { useLayoutEffect, useRef } from 'react'
import type { KeyboardEvent, ReactNode } from 'react'
import { optionForKey, scrollToShow, tabStop } from '../listbox.ts'
import styles from './OptionList.module.css'

// The room around an option for the ring of the keyboard, in pixels. The list keeps the same room as its padding.
const ringRoom = 3

export type Option = {
  key: string
  // The look of this option: its padding, and what it looks like when it is picked.
  className: string
  content: ReactNode
}

// A list in which one option is picked: the files and the gaps of the tab Coverage.
// The Tab key reaches one option only. The arrow keys, Home and End move from there and pick.
// So a long list is one stop for the keyboard, not hundreds.
export default function OptionList({
  label,
  labelledBy,
  className,
  options,
  picked,
  onPick,
}: {
  // The name of the list for a screen reader, or the id of the title that names it.
  label?: string
  labelledBy?: string
  className?: string
  options: Option[]
  // The place of the picked option, or -1 when none of these options is picked.
  picked: number
  onPick: (index: number) => void
}) {
  const list = useRef<HTMLDivElement>(null)
  const pickedKey = options[picked]?.key

  // The picked option always shows, also when a button outside the list picked it. Only the list scrolls,
  // never the page: the eye may be on the source at that moment.
  useLayoutEffect(() => {
    const box = list.current
    const option = box?.children[picked]
    if (box === null || !(option instanceof HTMLElement)) return
    box.scrollTop = scrollToShow(
      box.scrollTop,
      box.clientHeight,
      option.offsetTop,
      option.offsetTop + option.offsetHeight,
      ringRoom,
    )
  }, [picked, pickedKey])

  function onKeyDown(event: KeyboardEvent<HTMLDivElement>, index: number) {
    if (event.key === 'Enter' || event.key === ' ') {
      event.preventDefault()
      onPick(index)
      return
    }
    const next = optionForKey(index, options.length, event.key)
    if (next === null) return
    // The key moves in the list. It does not scroll the page as well.
    event.preventDefault()
    const option = list.current?.children[next]
    if (option instanceof HTMLElement) option.focus()
    onPick(next)
  }

  return (
    <div
      ref={list}
      role="listbox"
      aria-label={label}
      aria-labelledby={labelledBy}
      className={className === undefined ? styles.list : `${styles.list} ${className}`}
    >
      {options.map((option, index) => (
        <div
          key={option.key}
          role="option"
          aria-selected={index === picked}
          tabIndex={index === tabStop(picked) ? 0 : -1}
          className={`${styles.option} ${option.className}`}
          onClick={() => onPick(index)}
          onKeyDown={(event) => onKeyDown(event, index)}
        >
          {option.content}
        </div>
      ))}
    </div>
  )
}

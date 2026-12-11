import type { Verdict } from '../api.ts'
import type { SignOffMark } from '../report.ts'

// The icons of the design, as SVG line icons. Each one is drawn on a 16 by 16 grid.
// An icon is decoration unless it gets a label: then a screen reader reads the label.

type IconProps = {
  size: number
  label?: string
  className?: string
}

function accessibility(label: string | undefined) {
  return label === undefined ? ({ 'aria-hidden': true } as const) : ({ 'aria-label': label, role: 'img' } as const)
}

// The sign of the App: an arrow that turns back.
export function LogoIcon({ size, strokeWidth }: { size: number; strokeWidth: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden
    >
      <path d="M3.2 8a4.8 4.8 0 1 0 1.5-3.5" />
      <path d="M4.4 1.9v2.9h2.9" />
    </svg>
  )
}

export function PlusIcon({ size }: { size: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.8}
      strokeLinecap="round"
      aria-hidden
    >
      <path d="M8 3v10M3 8h10" />
    </svg>
  )
}

// An arrow head to the left: back to the page before.
export function BackIcon({ size }: { size: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.8}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden
    >
      <path d="M10 3.5L5.5 8l4.5 4.5" />
    </svg>
  )
}

// A magnifying glass: the sign of a search box.
export function SearchIcon({ size, className }: { size: number; className?: string }) {
  return (
    <svg
      className={className}
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.8}
      strokeLinecap="round"
      aria-hidden
    >
      <circle cx="7" cy="7" r="4.5" />
      <path d="M10.5 10.5L14 14" />
    </svg>
  )
}

// A box with a line: there is nothing to pick from.
export function NothingIcon({ size, className }: { size: number; className?: string }) {
  return (
    <svg
      className={className}
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.6}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden
    >
      <rect x="2" y="3" width="12" height="10" rx="2" />
      <path d="M5 8h6" />
    </svg>
  )
}

// "i" in a circle: a note to read before you go on.
export function InfoIcon({ size, className }: { size: number; className?: string }) {
  return (
    <svg
      className={className}
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.6}
      strokeLinecap="round"
      aria-hidden
    >
      <circle cx="8" cy="8" r="6.2" />
      <path d="M8 7.4v3.8M8 4.9v.01" />
    </svg>
  )
}

// An arrow head to the right: the next step.
export function NextIcon({ size, className }: { size: number; className?: string }) {
  return (
    <svg
      className={className}
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.6}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden
    >
      <path d="M6 3.5L10.5 8 6 12.5" />
    </svg>
  )
}

// A clock: the replay waits.
export function ClockIcon({ size }: { size: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.5}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden
    >
      <circle cx="8" cy="8" r="6.2" />
      <path d="M8 4.6V8l2.3 1.5" />
    </svg>
  )
}

// Two links of a chain: the address of the page.
export function LinkIcon({ size }: { size: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.7}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden
    >
      <path d="M6.8 9.2a3 3 0 0 0 4.3 0l2-2a3 3 0 0 0-4.3-4.3l-.8.8" />
      <path d="M9.2 6.8a3 3 0 0 0-4.3 0l-2 2a3 3 0 0 0 4.3 4.3l.8-.8" />
    </svg>
  )
}

// "!" in a circle: the sign of the state Failed. The line is a little thinner where the sign is drawn large.
export function FailedIcon({ size, strokeWidth = 2 }: { size: number; strokeWidth?: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      aria-hidden
    >
      <circle cx="8" cy="8" r="6.2" />
      <path d="M8 4.8v3.6M8 11v.01" />
    </svg>
  )
}

// Match is a check mark, Expected difference an equals sign, Mismatch a cross, Couldn't replay a warning triangle.
export function VerdictIcon({ verdict, size, label, className }: IconProps & { verdict: Verdict }) {
  const common = {
    className,
    width: size,
    height: size,
    viewBox: '0 0 16 16',
    fill: 'none',
    stroke: 'currentColor',
    strokeLinecap: 'round',
    ...accessibility(label),
  } as const
  switch (verdict) {
    case 'match':
      return (
        <svg {...common} strokeWidth={2.2} strokeLinejoin="round">
          <path d="M3 8.5l3.2 3.2L13 4.8" />
        </svg>
      )
    case 'expected':
      return (
        <svg {...common} strokeWidth={2.2}>
          <path d="M3.5 6h9M3.5 10.5h9" />
        </svg>
      )
    case 'mismatch':
      return (
        <svg {...common} strokeWidth={2.2}>
          <path d="M4.5 4.5l7 7M11.5 4.5l-7 7" />
        </svg>
      )
    case 'couldnt':
      return (
        <svg {...common} strokeWidth={2} strokeLinejoin="round">
          <path d="M8 2.2l6.3 11.3H1.7z" />
          <path d="M8 6.8v2.8M8 11.6v.01" />
        </svg>
      )
  }
}

// Three layers: all recorded runs.
export function RunsIcon({ size }: { size: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.6}
      strokeLinejoin="round"
      aria-hidden
    >
      <path d="M8 2l6 3-6 3-6-3z" />
      <path d="M2 8l6 3 6-3" />
      <path d="M2 11l6 3 6-3" />
    </svg>
  )
}

// An arrow head that points down: the row opens. The row turns it when it is open.
export function ChevronIcon({ size, className }: { size: number; className?: string }) {
  return (
    <svg
      className={className}
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.8}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden
    >
      <path d="M4 6l4 4 4-4" />
    </svg>
  )
}

// An arrow head that points up: the gap before.
export function ChevronUpIcon({ size }: { size: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.8}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden
    >
      <path d="M4 10l4-4 4 4" />
    </svg>
  )
}

// A check mark with a heavy line, for a small pill: the rule is approved.
export function CheckIcon({ size }: { size: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth={2.4}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden
    >
      <path d="M3 8.5l3.2 3.2L13 4.8" />
    </svg>
  )
}

// The mark of a fact of the sign-off: a check mark for good, a cross for bad, a triangle for a warning,
// and an "i" for a note. Each has its own shape, so colour is not the only sign.
export function SignOffIcon({ mark, size }: { mark: SignOffMark; size: number }) {
  const common = {
    width: size,
    height: size,
    viewBox: '0 0 16 16',
    fill: 'none',
    stroke: 'currentColor',
    strokeLinecap: 'round',
    'aria-hidden': true,
  } as const
  switch (mark) {
    case 'ok':
      return (
        <svg {...common} strokeWidth={2.4} strokeLinejoin="round">
          <path d="M3 8.5l3.2 3.2L13 4.8" />
        </svg>
      )
    case 'bad':
      return (
        <svg {...common} strokeWidth={2.4}>
          <path d="M4.5 4.5l7 7M11.5 4.5l-7 7" />
        </svg>
      )
    case 'warn':
      return (
        <svg {...common} strokeWidth={2.2} strokeLinejoin="round">
          <path d="M8 2.2l6.3 11.3H1.7z" />
          <path d="M8 6.8v2.8" />
        </svg>
      )
    case 'info':
      return (
        <svg {...common} strokeWidth={2.2}>
          <path d="M8 7.4v4M8 4.6v.01" />
        </svg>
      )
  }
}

import { segments } from '../replay.ts'
import styles from './HourBar.module.css'

type Props = {
  // What the bar counts, for a screen reader: "Hours pulled".
  label: string
  done: number
  total: number
  className?: string
}

// A bar of hours in pieces: the hours that are done, the hour in progress, and the hours still to come.
export default function HourBar({ label, done, total, className }: Props) {
  const classes = className === undefined ? styles.bar : `${styles.bar} ${className}`
  return (
    <div
      role="progressbar"
      aria-label={label}
      aria-valuemin={0}
      aria-valuemax={total}
      aria-valuenow={done}
      className={classes}
    >
      {segments(done, total).map((segment, index) => (
        // The pieces never change their order, so the place of a piece is its key.
        <span key={index} className={`${styles.segment} ${styles[segment]}`} />
      ))}
    </div>
  )
}

import type { Verdict } from '../api.ts'
import { verdictWords } from '../format.ts'
import { VerdictIcon } from './icons.tsx'
import styles from './VerdictName.module.css'

// The verdict of a group of the report: its icon, then its word, in the colour of the verdict.
// A name that the pages do not know is shown as it is, with no icon.
export default function VerdictName({ verdict, size, className }: { verdict: string; size: number; className?: string }) {
  const classes = className === undefined ? styles.name : `${styles.name} ${className}`
  if (!Object.hasOwn(verdictWords, verdict)) return <span className={classes}>{verdict}</span>
  const known = verdict as Verdict
  return (
    <span className={`${classes} ${styles[known]}`}>
      <VerdictIcon verdict={known} size={size} />
      {verdictWords[known]}
    </span>
  )
}

import type { Counts } from '../api.ts'
import { count, verdictRows, verdictWords, verdicts } from '../format.ts'
import { VerdictIcon } from './icons.tsx'
import styles from './VerdictCounts.module.css'

// The four verdict counts of a replay that is done, each with the icon of its verdict.
export default function VerdictCounts({ counts }: { counts: Counts }) {
  return (
    <div data-component="VerdictCounts" className={styles.counts}>
      {verdictRows(counts).map((row) => (
        <span key={row.verdict} className={`${styles.count} ${styles[row.verdict]}`} title={verdictWords[row.verdict]}>
          <VerdictIcon verdict={row.verdict} size={12} label={verdictWords[row.verdict]} />
          {count(row.runs)}
        </span>
      ))}
    </div>
  )
}

// What the four icons mean. It sits under the table of replays.
export function VerdictLegend() {
  return (
    <div className={styles.legend}>
      {verdicts.map((verdict) => (
        <span key={verdict} className={styles.legendItem}>
          <VerdictIcon verdict={verdict} size={12} className={styles[verdict]} />
          {verdictWords[verdict]}
        </span>
      ))}
    </div>
  )
}

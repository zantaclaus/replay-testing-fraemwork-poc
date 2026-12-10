import type { Counts } from '../api.ts'
import { verdictBar, verdictBarLabel } from '../report.ts'
import styles from './VerdictBar.module.css'

// All recorded runs as one bar, split by verdict. Match takes the room that the other verdicts leave.
export default function VerdictBar({ totals }: { totals: Counts }) {
  return (
    <div data-component="VerdictBar" role="img" aria-label={verdictBarLabel(totals)} className={styles.bar}>
      {verdictBar(totals).map((piece) => (
        <span
          key={piece.verdict}
          className={piece.width === null ? `${styles[piece.verdict]} ${styles.rest}` : styles[piece.verdict]}
          style={{ width: piece.width ?? undefined, minWidth: piece.minWidth }}
        />
      ))}
    </div>
  )
}

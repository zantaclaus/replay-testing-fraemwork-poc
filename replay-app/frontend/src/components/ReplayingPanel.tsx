import type { Progress } from '../api.ts'
import { count, percent, share, verdictRows, verdictWords } from '../format.ts'
import HourBar from './HourBar.tsx'
import { VerdictIcon } from './icons.tsx'
import styles from './ReplayingPanel.module.css'

// What the page of a replay shows while the new code replays the recorded runs.
export default function ReplayingPanel({ progress }: { progress: Progress }) {
  const runsShare = progress.runsToReplay === null ? 0 : percent(progress.runsReplayed, progress.runsToReplay)
  return (
    <section data-component="ReplayingPanel" className={`card ${styles.panel}`}>
      <h2 className={styles.title}>Replaying</h2>
      <div className={styles.bars}>
        <div>
          <div className={styles.barHead}>
            <span>Hours done</span>
            <span className={styles.numbers}>
              <strong>{count(progress.hoursReplayed)}</strong>
              {` / ${count(progress.hoursTotal)}`}
            </span>
          </div>
          <HourBar label="Hours done" done={progress.hoursReplayed} total={progress.hoursTotal} />
        </div>
        <div>
          <div className={styles.barHead}>
            <span>Runs done</span>
            <span className={styles.numbers}>
              <strong>{count(progress.runsReplayed)}</strong>
              {progress.runsToReplay !== null && ` / ${count(progress.runsToReplay)}`}
            </span>
          </div>
          <div
            role="progressbar"
            aria-label="Runs done"
            aria-valuemin={0}
            aria-valuemax={100}
            aria-valuenow={runsShare}
            className={styles.track}
          >
            <div className={styles.fill} style={{ width: `${runsShare}%` }} />
          </div>
        </div>
      </div>
      <h3 className={styles.sub}>Verdicts so far</h3>
      <div className={styles.tiles}>
        {verdictRows(progress.soFar).map((row) => (
          <div key={row.verdict} className={styles.tile}>
            <div className={`${styles.verdict} ${styles[row.verdict]}`}>
              <VerdictIcon verdict={row.verdict} size={14} />
              {verdictWords[row.verdict]}
            </div>
            <div className={styles.runs}>{count(row.runs)}</div>
            <div className={styles.share}>{share(row.runs, progress.soFar.runs)}</div>
          </div>
        ))}
      </div>
      {/* The framework tells the verdicts of an hour at its end, so these counts are behind "Runs done". */}
      <p className={styles.note}>The verdicts of an hour show when the hour is done.</p>
    </section>
  )
}

import { failedLine } from '../replay.ts'
import { FailedIcon } from './icons.tsx'
import styles from './FailedPanel.module.css'

type Props = {
  // Why the replay failed, in the words of the App.
  reason: string | null
  // Whether the replay of an hour had started when it failed. null: the App did not tell.
  partWay: boolean | null
}

// What the page of a replay shows once the replay has failed: the reason, and what it means for the result.
export default function FailedPanel({ reason, partWay }: Props) {
  return (
    <section data-component="FailedPanel" className={`card ${styles.panel}`}>
      <span className={styles.sign}>
        <FailedIcon size={20} strokeWidth={1.8} />
      </span>
      <div className={styles.text}>
        <h2 className={styles.title}>The replay failed</h2>
        {reason !== null && <p className={styles.reason}>{reason}</p>}
        <p className={styles.next}>{failedLine(partWay)}</p>
      </div>
    </section>
  )
}

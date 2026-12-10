import type { QueuePlace } from '../api.ts'
import { queueLine } from '../replay.ts'
import { ClockIcon } from './icons.tsx'
import styles from './QueuedPanel.module.css'

// What the page of a replay shows while the replay waits: its place in line.
export default function QueuedPanel({ queue }: { queue: QueuePlace | null }) {
  return (
    <section data-component="QueuedPanel" className={`card ${styles.panel}`}>
      <span className={styles.sign}>
        <ClockIcon size={22} />
      </span>
      <h2 className={styles.title}>Waiting for a free worker</h2>
      {queue !== null && <p className={styles.line}>{queueLine(queue)}</p>}
    </section>
  )
}

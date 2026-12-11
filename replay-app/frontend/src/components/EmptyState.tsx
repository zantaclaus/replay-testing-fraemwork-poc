import styles from './EmptyState.module.css'
import { LogoIcon } from './icons.tsx'
import NewReplayLink from './NewReplayLink.tsx'

// What the page Replays shows before the first replay.
export default function EmptyState() {
  return (
    <div data-component="EmptyState" className={`card ${styles.empty}`}>
      <span className={styles.icon}>
        <LogoIcon size={24} strokeWidth={1.5} />
      </span>
      <h2 className={styles.title}>No replays yet</h2>
      <p className={styles.text}>Replay recorded runs with new code and see where the result differs.</p>
      <NewReplayLink className={styles.action} />
    </div>
  )
}

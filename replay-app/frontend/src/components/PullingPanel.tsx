import { count } from '../format.ts'
import { alreadyThere, pulledOf } from '../replay.ts'
import HourBar from './HourBar.tsx'
import { InfoIcon } from './icons.tsx'
import styles from './PullingPanel.module.css'

type Props = {
  // How many of the missing hours are pulled by now.
  pulled: number
  // How many hours of the time range the App did not have when the pull started.
  missing: number
  // All hours of the time range.
  hours: number
}

// What the page of a replay shows while the App pulls the hours that it does not have yet.
export default function PullingPanel({ pulled, missing, hours }: Props) {
  return (
    <section data-component="PullingPanel" className={`card ${styles.panel}`}>
      <div className={styles.top}>
        <h2 className={styles.title}>Pulling data</h2>
        {missing > 0 && (
          <span className={styles.count}>
            <strong className={styles.number}>{count(pulled)}</strong>
            {pulledOf(missing)}
          </span>
        )}
      </div>
      {missing > 0 && <HourBar label="Hours pulled" done={pulled} total={missing} className={styles.bar} />}
      <p className={styles.there}>{alreadyThere(hours, missing)}</p>
      <div className={styles.note}>
        <InfoIcon size={16} />
        You can close this page. The replay goes on.
      </div>
    </section>
  )
}

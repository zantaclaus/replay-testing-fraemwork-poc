import { Fragment } from 'react'
import type { Report } from '../api.ts'
import { timeAndMemory } from '../report.ts'
import type { TabKey } from '../report.ts'
import styles from './TimeAndMemoryCard.module.css'

// What the replay cost: its time, and the peaks of memory and disk that the framework measured.
export default function TimeAndMemoryCard({
  report,
  wallMs,
  onOpen,
}: {
  report: Report
  // The time from the start of the replay to its end, when the App knows both.
  wallMs: number | null
  onOpen: (tab: TabKey) => void
}) {
  return (
    <section data-component="TimeAndMemoryCard" className={`card ${styles.card}`}>
      <div className={styles.head}>
        <h2 className="card-title">Time and memory</h2>
        <button type="button" className="link-button" onClick={() => onOpen('resources')}>
          Charts
        </button>
      </div>
      <dl className={styles.facts}>
        {timeAndMemory(report, wallMs).map((fact) => (
          <Fragment key={fact.name}>
            <dt>{fact.name}</dt>
            <dd>{fact.value}</dd>
          </Fragment>
        ))}
      </dl>
    </section>
  )
}

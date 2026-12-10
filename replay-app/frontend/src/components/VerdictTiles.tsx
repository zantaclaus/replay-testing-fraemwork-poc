import type { Report } from '../api.ts'
import { verdictTiles } from '../report.ts'
import { RunsIcon, VerdictIcon } from './icons.tsx'
import VerdictBar from './VerdictBar.tsx'
import styles from './VerdictTiles.module.css'

// The top of the Overview: all recorded runs, then the share of each verdict, and the same as one bar.
export default function VerdictTiles({ report }: { report: Report }) {
  return (
    <section data-component="VerdictTiles" className={`card ${styles.tiles}`}>
      <div className={styles.grid}>
        {verdictTiles(report).map((tile) => (
          <div key={tile.key} className={styles.tile}>
            <div className={`${styles.name} ${styles[tile.key]}`}>
              {tile.key === 'runs' ? <RunsIcon size={15} /> : <VerdictIcon verdict={tile.key} size={15} />}
              {tile.name}
            </div>
            <div className={styles.value}>{tile.value}</div>
            <div className={styles.line}>{tile.line}</div>
          </div>
        ))}
      </div>
      <VerdictBar totals={report.totals} />
    </section>
  )
}

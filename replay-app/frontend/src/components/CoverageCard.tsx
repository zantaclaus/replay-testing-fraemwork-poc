import type { Coverage } from '../api.ts'
import { count, share } from '../format.ts'
import { coverageLine, lineCounts } from '../report.ts'
import type { LineCounts, TabKey } from '../report.ts'
import styles from './CoverageCard.module.css'

// The three kinds of line with code, in the order of the bar and of its legend.
const kinds: [keyof LineCounts, string][] = [
  ['covered', 'covered'],
  ['partlyRun', 'partly run'],
  ['neverRun', 'never run'],
]

// How much of the code in scope the replayed runs ran, and what the framework concludes from it.
export default function CoverageCard({ coverage, onOpen }: { coverage: Coverage; onOpen: (tab: TabKey) => void }) {
  const lines = lineCounts(coverage)
  const label = kinds.map(([kind, word]) => `${word} ${count(lines[kind])}`).join(', ')
  return (
    <section data-component="CoverageCard" className={`card ${styles.card}`}>
      <div className={styles.head}>
        <h2 className="card-title">Coverage</h2>
        {coverage.measured && (
          <button type="button" className="link-button" onClick={() => onOpen('coverage')}>
            Open the source
          </button>
        )}
      </div>
      {coverage.measured ? (
        <>
          <div className={styles.value}>{share(coverage.coveredLines, coverage.lines)}</div>
          <div className={styles.line}>{coverageLine(coverage)}</div>
          <div role="img" aria-label={`${label[0].toUpperCase()}${label.slice(1)}`} className={styles.bar}>
            {kinds
              .filter(([kind]) => lines[kind] > 0)
              .map(([kind]) => (
                <span key={kind} className={styles[kind]} style={{ flexGrow: lines[kind] }} />
              ))}
          </div>
          <div className={styles.legend}>
            {kinds.map(([kind, word]) => (
              <span key={kind} className={styles.legendItem}>
                <span className={`${styles.swatch} ${styles[kind]}`} />
                {`${word} ${count(lines[kind])}`}
              </span>
            ))}
          </div>
        </>
      ) : (
        <p className={styles.none}>Coverage was not measured in this replay.</p>
      )}
    </section>
  )
}

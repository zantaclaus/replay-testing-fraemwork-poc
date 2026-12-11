import type { Coverage } from '../api.ts'
import { coveredLine, filesLine, verdictBanner } from '../coverage.ts'
import { count, share } from '../format.ts'
import { lineCounts } from '../report.ts'
import styles from './CoverageSummary.module.css'
import { VerdictIcon } from './icons.tsx'

// The icon of each tone of the verdict, so that colour is not the only sign: a check mark, a triangle, a cross.
const toneIcons = { ok: 'match', warn: 'couldnt', bad: 'mismatch' } as const

// The coverage of the replay in numbers: the share of the lines that were fully run, the lines that were
// partly run and never run, the files, and the verdict of the framework with its reasons.
export default function CoverageSummary({ coverage }: { coverage: Coverage }) {
  const lines = lineCounts(coverage)
  const banner = verdictBanner(coverage)
  return (
    <section data-component="CoverageSummary" className={`card ${styles.summary}`}>
      <div>
        <div className={styles.share}>{share(coverage.coveredLines, coverage.lines)}</div>
        <div className={styles.word}>{coveredLine(coverage)}</div>
      </div>
      <div className={styles.numbers}>
        <div>
          {/* A number has the colour of its gap only when there is such a gap. */}
          <div className={lines.partlyRun > 0 ? `${styles.number} ${styles.partlyRun}` : styles.number}>
            {count(lines.partlyRun)}
          </div>
          <div className={styles.word}>partly run</div>
        </div>
        <div>
          <div className={lines.neverRun > 0 ? `${styles.number} ${styles.neverRun}` : styles.number}>
            {count(lines.neverRun)}
          </div>
          <div className={styles.word}>never run</div>
        </div>
        <div>
          <div className={styles.number}>{count(coverage.files.length)}</div>
          <div className={styles.word}>{filesLine(coverage)}</div>
        </div>
      </div>
      <div className={`${styles.banner} ${styles[banner.tone]}`}>
        <VerdictIcon verdict={toneIcons[banner.tone]} size={15} className={styles.icon} />
        <span>
          <strong>{banner.title}</strong>
          {banner.text === '' ? '' : ` ${banner.text}`}
        </span>
      </div>
    </section>
  )
}

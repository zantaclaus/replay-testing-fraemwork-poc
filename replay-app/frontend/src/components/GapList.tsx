import { useId } from 'react'
import type { ListedGap } from '../coverage.ts'
import { count } from '../format.ts'
import Breakable from './Breakable.tsx'
import styles from './GapList.module.css'
import OptionList from './OptionList.tsx'

// The gaps of the coverage: each one is a line of a file that a class never ran, or ran only partly.
// A click on a gap opens its file at that line.
export default function GapList({
  gaps,
  total,
  note,
  picked,
  onPick,
}: {
  gaps: ListedGap[]
  // How many gaps the replay has. The list can hold fewer: then the note says so.
  total: number
  note: string | null
  // The place of the picked gap in the list, or nothing when no gap is picked.
  picked: number | null
  onPick: (gap: number) => void
}) {
  const titleId = useId()
  return (
    <section data-component="GapList" className={`card ${styles.card}`}>
      <h2 id={titleId} className={styles.title}>
        Gaps <span className={styles.count}>{count(total)}</span>
      </h2>
      {gaps.length === 0 ? (
        <p className={styles.none}>{total === 0 ? 'Every line with code was fully run.' : 'The report lists no gap.'}</p>
      ) : (
        <OptionList
          labelledBy={titleId}
          className={styles.gaps}
          picked={picked ?? -1}
          onPick={onPick}
          options={gaps.map((gap, index) => ({
            key: gap.key,
            className: index === picked ? `${styles.gap} ${styles.picked}` : styles.gap,
            content: (
              <>
                <span className={styles.top}>
                  {/* The word next to the dot says the kind of the gap, so colour is not the only sign. */}
                  <span className={gap.mark === null ? styles.dot : `${styles.dot} ${styles[gap.mark]}`} />
                  {/* A long name goes on in the next line after a dot: the line stays with the end of the name. */}
                  <Breakable text={gap.label} after="." className={styles.label} />
                  <span className={styles.kind}>{gap.kind}</span>
                </span>
                <Breakable text={gap.className} after="." className={styles.className} />
              </>
            ),
          }))}
        />
      )}
      {note !== null && <p className={styles.note}>{note}</p>}
    </section>
  )
}

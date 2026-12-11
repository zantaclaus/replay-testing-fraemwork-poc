import { useLayoutEffect, useMemo, useRef } from 'react'
import type { SourceFile } from '../api.ts'
import { gapsWithoutSource, lineMarks, markCounts, scrollForLine, sourceLines } from '../coverage.ts'
import Breakable from './Breakable.tsx'
import { ChevronIcon, ChevronUpIcon } from './icons.tsx'
import styles from './SourceView.module.css'

// The source of one file, with a mark on each line that holds code: covered, partly run or never run.
// Two buttons step through the gaps of the report. The view scrolls the line of the picked gap to its middle.
export default function SourceView({
  path,
  file,
  line,
  jump,
  canStep,
  onStep,
}: {
  path: string
  // The file of that path. The report can list a gap of a file that it does not hold.
  file: SourceFile | undefined
  // The line of the picked gap, when a gap of this file is picked.
  line: number | null
  // It grows with every step to a gap, so that the view goes to the line again after the reader scrolled away.
  jump: number
  // Whether the report lists a gap to step to.
  canStep: boolean
  onStep: (direction: 1 | -1) => void
}) {
  const pane = useRef<HTMLDivElement>(null)
  const lines = useMemo(() => (file === undefined ? [] : sourceLines(file)), [file])

  // The window on the lines goes to the line of the picked gap, and to the top of a file with no picked gap.
  useLayoutEffect(() => {
    const box = pane.current
    if (box === null) return
    box.scrollLeft = 0
    box.scrollTop = line === null ? 0 : scrollForLine(line, box.clientHeight)
  }, [path, line, jump])

  return (
    <section data-component="SourceView" className={`card ${styles.view}`}>
      <div className={styles.head}>
        <h2 className={styles.path}>
          <Breakable text={path} after="/" />
        </h2>
        <div className={styles.steps}>
          <button type="button" className={styles.step} disabled={!canStep} onClick={() => onStep(-1)}>
            <ChevronUpIcon size={14} />
            Previous gap
          </button>
          <button type="button" className={styles.step} disabled={!canStep} onClick={() => onStep(1)}>
            <ChevronIcon size={14} />
            Next gap
          </button>
        </div>
      </div>
      {file === undefined ? (
        <p className={styles.none}>The report does not hold this file.</p>
      ) : (
        <>
          <div className={styles.legend}>
            {markCounts(file).map((mark) => (
              <span key={mark.key}>
                <span className={`${styles.sign} ${styles[mark.key]}`}>{mark.sign}</span>
                {` ${mark.text}`}
              </span>
            ))}
            <span className={styles.noMark}>No mark: no code of the scope on this line</span>
          </div>
          {lines.length === 0 ? (
            <div className={styles.none}>
              <p>The report does not hold the text of this file. It holds the numbers of its lines.</p>
              {gapsWithoutSource(file).map((text) => (
                <p key={text}>{text}</p>
              ))}
            </div>
          ) : (
            <div className={styles.code}>
              {/* The keyboard can reach the lines and scroll them. */}
              <div ref={pane} role="group" aria-label={`Source of ${path}`} tabIndex={0} className={styles.pane}>
                <div className={styles.lines}>
                  {lines.map((one) => (
                    <div
                      key={one.number}
                      aria-current={one.number === line ? 'true' : undefined}
                      className={[
                        styles.line,
                        one.mark === null ? '' : styles[one.mark],
                        one.number === line ? styles.current : '',
                      ]
                        .filter((name) => name !== '')
                        .join(' ')}
                    >
                      <span className={styles.number}>{one.number}</span>
                      {/* The sign says what the colour of the line says, so colour is not the only sign. */}
                      {one.mark === null ? (
                        <span className={styles.mark} />
                      ) : (
                        <span role="img" aria-label={lineMarks[one.mark].word} className={styles.mark}>
                          {lineMarks[one.mark].sign}
                        </span>
                      )}
                      <span className={styles.text}>{one.code}</span>
                    </div>
                  ))}
                </div>
              </div>
            </div>
          )}
        </>
      )}
    </section>
  )
}

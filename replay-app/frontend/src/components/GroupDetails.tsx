import { Fragment, useId } from 'react'
import type { Group } from '../api.ts'
import { differenceRow, runIdsTitle, whyNoDifferences } from '../report.ts'
import styles from './GroupDetails.module.css'

const differencesTitle = 'Differences of the first run'

// What an open group shows: the differences of its first run, or why it has none, and then its run ids.
// A value of a recorded field is there only when the field is on the allowlist. The framework decides that.
export default function GroupDetails({ group, settings }: { group: Group; settings: Record<string, string> }) {
  const why = whyNoDifferences(group, settings)
  const runIdsTitleId = useId()
  return (
    <div data-component="GroupDetails" className={styles.details}>
      {group.differences.length > 0 && (
        <div>
          <div className={styles.title}>{differencesTitle}</div>
          {/* A table for a screen reader. Its rows are laid out on one grid, so that the columns line up. */}
          <div role="table" aria-label={differencesTitle} className={styles.differences}>
            <div role="row" className={styles.line}>
              {['Path', 'Change', 'Recorded', 'Replayed', 'Rule'].map((name) => (
                <span key={name} role="columnheader" className={styles.column}>
                  {name}
                </span>
              ))}
            </div>
            {group.differences.map(differenceRow).map((row, index) => (
              <div key={index} role="row" className={styles.line}>
                <span role="cell" className={styles.mono}>
                  {row.path}
                </span>
                <span role="cell">{row.change}</span>
                <span role="cell" className={styles.mono}>
                  {row.recorded}
                </span>
                <span role="cell" className={styles.mono}>
                  {row.replayed}
                </span>
                <span role="cell" className={styles.rule}>
                  {row.rule}
                </span>
              </div>
            ))}
          </div>
        </div>
      )}
      {why !== null && (
        <div>
          <div className={styles.title}>{why.title}</div>
          <div className={styles.why}>{why.text}</div>
        </div>
      )}
      {group.runIds.length > 0 && (
        <div>
          <div id={runIdsTitleId} className={styles.title}>
            {runIdsTitle(group)}
          </div>
          {/* The report keeps up to 1,000 run ids of a group. A long list scrolls inside its box, so the
              keyboard can reach the box: then the arrow keys scroll it. An id stays in one piece: the text
              does not wrap by itself, and a line can break only between two ids, where a <wbr> stands. */}
          <div role="group" aria-labelledby={runIdsTitleId} tabIndex={0} className={styles.ids}>
            {group.runIds.map((id, index) => (
              <Fragment key={index}>
                {index > 0 && <wbr />}
                {index < group.runIds.length - 1 ? `${id}, ` : id}
              </Fragment>
            ))}
          </div>
        </div>
      )}
      {/* An open group never stays empty. */}
      {group.differences.length === 0 && why === null && group.runIds.length === 0 && (
        <div className={styles.why}>The report has no details of this group.</div>
      )}
    </div>
  )
}

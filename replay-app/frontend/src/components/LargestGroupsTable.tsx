import type { Report } from '../api.ts'
import { count, share } from '../format.ts'
import { bySize, groupKey, largestGroupCount } from '../report.ts'
import type { TabKey } from '../report.ts'
import styles from './LargestGroupsTable.module.css'
import VerdictName from './VerdictName.tsx'

// The groups with the most runs. The tab Not a Match has all of them.
export default function LargestGroupsTable({
  report,
  onOpen,
  className,
}: {
  report: Report
  onOpen: (tab: TabKey) => void
  className?: string
}) {
  const groups = bySize(report.groups).slice(0, largestGroupCount)
  return (
    <section
      data-component="LargestGroupsTable"
      className={className === undefined ? `card ${styles.card}` : `card ${styles.card} ${className}`}
    >
      <div className={styles.head}>
        <h2 className="card-title">Largest groups</h2>
        <button type="button" className="link-button" onClick={() => onOpen('not-a-match')}>
          Open the groups
        </button>
      </div>
      {groups.length === 0 ? (
        <p className={styles.none}>Every recorded run is a Match.</p>
      ) : (
        <div className={styles.scroll}>
          <table className={styles.groups}>
            <thead>
              <tr>
                <th scope="col" className={styles.reason}>
                  Reason
                </th>
                <th scope="col" className={styles.verdict}>
                  Verdict
                </th>
                <th scope="col" className={`${styles.runs} ${styles.number}`}>
                  Runs
                </th>
                <th scope="col" className={`${styles.share} ${styles.number}`}>
                  Share
                </th>
              </tr>
            </thead>
            <tbody>
              {groups.map((group) => (
                <tr key={groupKey(group)}>
                  <td>
                    <div>{group.reason}</div>
                    <div className={styles.kind}>{group.reasonKind}</div>
                  </td>
                  <td className={styles.verdictCell}>
                    <VerdictName verdict={group.verdict} size={13} />
                  </td>
                  <td className={styles.number}>{count(group.runs)}</td>
                  <td className={styles.number}>{share(group.runs, report.totals.runs)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  )
}

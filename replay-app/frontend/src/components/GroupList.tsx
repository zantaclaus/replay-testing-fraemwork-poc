import type { Group } from '../api.ts'
import { groupKey, groupsFooter } from '../report.ts'
import styles from './GroupList.module.css'
import GroupRow from './GroupRow.tsx'

// The groups that the filters leave, the largest first, and the count of them under the list.
export default function GroupList({
  groups,
  all,
  runs,
  zone,
  days,
  settings,
  open,
  onToggle,
}: {
  groups: Group[]
  // How many groups the report has, before any filter.
  all: number
  runs: number
  zone: string
  days: boolean
  settings: Record<string, string>
  // The keys of the groups that are open.
  open: ReadonlySet<string>
  onToggle: (key: string) => void
}) {
  return (
    <section data-component="GroupList" className={`card ${styles.list}`}>
      <div className={styles.scroll}>
        <div className={styles.rows}>
          <div aria-hidden className={styles.header}>
            <span>Verdict</span>
            <span>Reason</span>
            <span className={styles.number}>Runs</span>
            <span className={styles.number}>Share</span>
            {/* The hours of a group are hours of the production zone, so the header names that zone. */}
            <span>{`Hours (${zone})`}</span>
            <span />
          </div>
          {groups.map((group) => {
            const key = groupKey(group)
            return (
              <GroupRow
                key={key}
                group={group}
                runs={runs}
                days={days}
                settings={settings}
                open={open.has(key)}
                onToggle={() => onToggle(key)}
              />
            )
          })}
        </div>
      </div>
      {groups.length === 0 && (
        <p className={styles.none}>{all === 0 ? 'Every recorded run is a Match.' : 'No group matches this filter.'}</p>
      )}
      <div className={styles.footer}>{groupsFooter(groups.length, all)}</div>
    </section>
  )
}

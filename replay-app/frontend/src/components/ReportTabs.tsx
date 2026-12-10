import type { KeyboardEvent } from 'react'
import type { Report } from '../api.ts'
import { reportPanelId, tabCount, tabForKey, tabId, tabKeys, tabWords } from '../report.ts'
import type { TabKey } from '../report.ts'
import styles from './ReportTabs.module.css'

// The six tabs of the report. Some carry a small count: the groups, the rules, the gaps, the hours.
// The arrow keys, Home and End move from tab to tab, and open the tab that they reach.
export default function ReportTabs({
  report,
  open,
  onOpen,
}: {
  report: Report
  open: TabKey
  onOpen: (tab: TabKey) => void
}) {
  function onKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    const to = tabForKey(open, event.key)
    if (to === null) return
    event.preventDefault()
    onOpen(to)
    document.getElementById(tabId(to))?.focus()
  }

  return (
    <div role="tablist" aria-label="Report" data-component="ReportTabs" className={styles.tabs} onKeyDown={onKeyDown}>
      {tabKeys.map((tab) => {
        const tally = tabCount(tab, report)
        return (
          <button
            key={tab}
            type="button"
            role="tab"
            id={tabId(tab)}
            aria-selected={tab === open}
            aria-controls={reportPanelId}
            // Tab reaches the open tab only. The arrow keys reach the others.
            tabIndex={tab === open ? 0 : -1}
            className={tab === open ? `${styles.tab} ${styles.open}` : styles.tab}
            onClick={() => onOpen(tab)}
          >
            {tabWords[tab]}
            {/* The space is for the name that a screen reader says, like "Hours 24". It takes no room. */}
            {tally !== null && ' '}
            {tally !== null && <span className={styles.count}>{tally}</span>}
          </button>
        )
      })}
    </div>
  )
}

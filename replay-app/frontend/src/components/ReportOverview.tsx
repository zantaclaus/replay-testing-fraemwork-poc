import type { Replay, Report } from '../api.ts'
import type { TabKey } from '../report.ts'
import CoverageCard from './CoverageCard.tsx'
import LargestGroupsTable from './LargestGroupsTable.tsx'
import NotAMatchPerHourChart from './NotAMatchPerHourChart.tsx'
import styles from './ReportOverview.module.css'
import SignOffList from './SignOffList.tsx'
import TimeAndMemoryCard from './TimeAndMemoryCard.tsx'
import VerdictTiles from './VerdictTiles.tsx'

// The tab Overview: the report at a glance. Its links open the tab that has the details.
export default function ReportOverview({
  replay,
  report,
  onOpen,
}: {
  replay: Replay
  report: Report
  onOpen: (tab: TabKey) => void
}) {
  // The replay step of the framework does not see the pull. The App knows when the whole replay started and ended.
  const wallMs =
    replay.startedAt !== null && replay.finishedAt !== null
      ? Date.parse(replay.finishedAt) - Date.parse(replay.startedAt)
      : null
  return (
    <div className={styles.overview}>
      <VerdictTiles report={report} />
      <div className={styles.row}>
        <NotAMatchPerHourChart className={styles.wide} report={report} zone={replay.zone} onOpen={onOpen} />
        <SignOffList className={styles.side} report={report} />
      </div>
      <div className={`${styles.row} ${styles.fromTop}`}>
        <LargestGroupsTable className={styles.wide} report={report} onOpen={onOpen} />
        <div className={`${styles.side} ${styles.stack}`}>
          <CoverageCard coverage={report.coverage} onOpen={onOpen} />
          <TimeAndMemoryCard report={report} wallMs={wallMs} onOpen={onOpen} />
        </div>
      </div>
    </div>
  )
}

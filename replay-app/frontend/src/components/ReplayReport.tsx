import { useQuery } from '@tanstack/react-query'
import { getReport } from '../api.ts'
import type { Replay } from '../api.ts'
import { reportPanelId, tabId } from '../report.ts'
import type { TabKey } from '../report.ts'
import styles from './ReplayReport.module.css'
import ReportCoverage from './ReportCoverage.tsx'
import ReportHours from './ReportHours.tsx'
import ReportNotAMatch from './ReportNotAMatch.tsx'
import ReportOverview from './ReportOverview.tsx'
import ReportResources from './ReportResources.tsx'
import ReportRules from './ReportRules.tsx'
import ReportTabs from './ReportTabs.tsx'

// The report of a replay that is done: the tabs, and the tab that is open under them.
// The page asks the App for the report once. The report of a replay that is done does not change.
export default function ReplayReport({
  replay,
  tab,
  onOpen,
}: {
  replay: Replay
  tab: TabKey
  onOpen: (tab: TabKey) => void
}) {
  const report = useQuery({
    queryKey: ['report', replay.id],
    queryFn: () => getReport(replay.id),
    staleTime: Infinity,
  })

  if (report.data === undefined) {
    return report.isError ? (
      <p className={`card ${styles.note} ${styles.failure}`} role="alert">
        {`${report.error.message} `}
        <button type="button" className="link-button" onClick={() => void report.refetch()}>
          Try again
        </button>
      </p>
    ) : (
      <p className={`card ${styles.note}`}>Loading the report…</p>
    )
  }

  // A link inside a tab opens another tab. The focus goes to that tab, so that the keyboard and the eye follow.
  function openFromPanel(next: TabKey) {
    onOpen(next)
    document.getElementById(tabId(next))?.focus()
  }

  return (
    <>
      <ReportTabs report={report.data} open={tab} onOpen={onOpen} />
      <div role="tabpanel" id={reportPanelId} aria-labelledby={tabId(tab)}>
        {tab === 'overview' ? (
          <ReportOverview replay={replay} report={report.data} onOpen={openFromPanel} />
        ) : tab === 'not-a-match' ? (
          <ReportNotAMatch report={report.data} zone={replay.zone} />
        ) : tab === 'rules' ? (
          <ReportRules rules={report.data.rules} />
        ) : tab === 'coverage' ? (
          <ReportCoverage coverage={report.data.coverage} />
        ) : tab === 'resources' ? (
          <ReportResources report={report.data} />
        ) : (
          <ReportHours hours={report.data.hours} zone={replay.zone} />
        )}
      </div>
    </>
  )
}

import { useQuery } from '@tanstack/react-query'
import { getReport } from '../api.ts'
import type { Replay } from '../api.ts'
import { reportPanelId, tabId, tabWords } from '../report.ts'
import type { TabKey } from '../report.ts'
import styles from './ReplayReport.module.css'
import ReportNotAMatch from './ReportNotAMatch.tsx'
import ReportOverview from './ReportOverview.tsx'
import ReportTabs from './ReportTabs.tsx'

// A tab that the App does not show yet. The page of the framework has the same view under the same name.
function NotBuiltYet({ tab, page }: { tab: TabKey; page: string }) {
  return (
    <p className={`card ${styles.note}`}>
      {`The App does not show the tab ${tabWords[tab]} yet. The report of the framework has it. `}
      <a href={`${page}#${tab}`} target="_blank" rel="noreferrer">
        Open the report of the framework
      </a>
    </p>
  )
}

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
        ) : (
          <NotBuiltYet tab={tab} page={report.data.page} />
        )}
      </div>
    </>
  )
}

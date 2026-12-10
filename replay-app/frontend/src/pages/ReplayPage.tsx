import { useQuery } from '@tanstack/react-query'
import { useParams, useSearchParams } from 'react-router'
import { getReplay, hasEnded, refreshMs } from '../api.ts'
import FailedPanel from '../components/FailedPanel.tsx'
import PhaseSteps from '../components/PhaseSteps.tsx'
import PullingPanel from '../components/PullingPanel.tsx'
import QueuedPanel from '../components/QueuedPanel.tsx'
import ReplayHeader, { ReplayBreadcrumb } from '../components/ReplayHeader.tsx'
import ReplayingPanel from '../components/ReplayingPanel.tsx'
import ReplayReport from '../components/ReplayReport.tsx'
import { tabOf } from '../report.ts'
import type { TabKey } from '../report.ts'
import styles from './ReplayPage.module.css'

// The page of one replay. Its address holds the replay id, so the page can be opened again and shared.
// Once the replay is done, the address also holds the open tab of the report, like ?tab=not-a-match.
export default function ReplayPage() {
  const { id = '' } = useParams()
  const [params, setParams] = useSearchParams()
  const tab = tabOf(params.get('tab'))

  // A tab does not add a step to the history of the browser: Back leaves the replay, as it does on every other page.
  function openTab(next: TabKey) {
    setParams(
      (before) => {
        const after = new URLSearchParams(before)
        if (next === 'overview') after.delete('tab')
        else after.set('tab', next)
        return after
      },
      { replace: true },
    )
  }

  const status = useQuery({
    queryKey: ['replay', id],
    queryFn: () => getReplay(id),
    // While the replay waits or runs, the page asks the App again. It stops once the replay is done or failed,
    // and when the App has no replay to show.
    refetchInterval: (query) => {
      const known = query.state.data
      if (known === undefined) return query.state.status === 'error' ? false : refreshMs
      return hasEnded(known.replay.state) ? false : refreshMs
    },
  })

  if (status.data === undefined) {
    return (
      <main className={styles.page}>
        <ReplayBreadcrumb id={id} />
        {status.isError ? (
          <p className={`card ${styles.note} ${styles.failure}`} role="alert">
            {status.error.message}
          </p>
        ) : (
          <p className={`card ${styles.note}`}>Loading the replay…</p>
        )}
      </main>
    )
  }

  const { replay, queue, progress, failedPartWay } = status.data
  return (
    <main className={styles.page}>
      {/* The App did not answer the last question. The page keeps what it knows, and asks again. */}
      {status.isError && (
        <p className={`card ${styles.note} ${styles.failure} ${styles.stale}`} role="alert">
          {`The page could not update: ${status.error.message}`}
        </p>
      )}
      <ReplayHeader replay={replay} tab={replay.state === 'done' ? tab : null} />
      {replay.state !== 'done' && replay.state !== 'failed' && <PhaseSteps state={replay.state} />}
      {replay.state === 'queued' && <QueuedPanel queue={queue} />}
      {replay.state === 'pulling' && (
        <PullingPanel
          pulled={replay.hoursSoFar?.done ?? 0}
          missing={replay.hoursSoFar?.of ?? 0}
          hours={replay.hours}
        />
      )}
      {replay.state === 'replaying' && progress !== null && <ReplayingPanel progress={progress} />}
      {replay.state === 'failed' && <FailedPanel reason={replay.failure} partWay={failedPartWay} />}
      {replay.state === 'done' && <ReplayReport replay={replay} tab={tab} onOpen={openTab} />}
    </main>
  )
}

import { useQuery } from '@tanstack/react-query'
import { hasEnded, listReplays, refreshMs } from '../api.ts'
import EmptyState from '../components/EmptyState.tsx'
import NewReplayLink from '../components/NewReplayLink.tsx'
import PageHeader from '../components/PageHeader.tsx'
import ReplaysTable from '../components/ReplaysTable.tsx'
import { VerdictLegend } from '../components/VerdictCounts.tsx'
import styles from './ReplaysPage.module.css'

// The first page of the App: all replays, the newest first, and the button New replay.
export default function ReplaysPage() {
  const replays = useQuery({
    queryKey: ['replays'],
    queryFn: listReplays,
    // While a replay waits or runs, the list asks the App again.
    refetchInterval: (query) => (query.state.data?.some((replay) => !hasEnded(replay.state)) ? refreshMs : false),
  })
  const list = replays.data

  return (
    <main className={styles.page}>
      <PageHeader title="Replays" count={list !== undefined && list.length > 0 ? list.length : undefined}>
        <NewReplayLink />
      </PageHeader>
      {replays.isPending && <p className={`card ${styles.note}`}>Loading the replays…</p>}
      {replays.isError && (
        <p className={`card ${styles.note} ${styles.error}`} role="alert">
          {replays.error.message}
        </p>
      )}
      {list?.length === 0 && <EmptyState />}
      {list !== undefined && list.length > 0 && (
        <>
          <ReplaysTable replays={list} />
          <VerdictLegend />
        </>
      )}
    </main>
  )
}

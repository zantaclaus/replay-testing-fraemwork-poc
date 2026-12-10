import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router'
import { hasEnded, listReplays } from '../api.ts'
import type { Replay } from '../api.ts'
import { count, localTime, share, shortDigest, stateWords, timeRange, verdictWords } from '../format.ts'

// The result of a replay in one line: the counts once it is done, the reason when it failed.
function resultInShort(replay: Replay): string {
  if (replay.state === 'failed') return replay.failure ?? ''
  if (replay.totals === null) return ''
  const { runs, match, mismatch, couldnt } = replay.totals
  return [
    `${count(runs)} runs`,
    `${verdictWords.match} ${share(match, runs)}`,
    `${verdictWords.mismatch} ${count(mismatch)}`,
    `${verdictWords.couldnt} ${count(couldnt)}`,
  ].join(' · ')
}

export default function ReplaysPage() {
  const replays = useQuery({
    queryKey: ['replays'],
    queryFn: listReplays,
    // While a replay waits or runs, the list asks again every few seconds.
    refetchInterval: (query) => (query.state.data?.some((replay) => !hasEnded(replay.state)) ? 3000 : false),
  })

  return (
    <>
      <h1>Replays</h1>
      <p>
        <Link to="/new">New replay</Link>
      </p>
      {replays.isPending && <p>Loading the replays…</p>}
      {replays.isError && <p className="error">{replays.error.message}</p>}
      {replays.data?.length === 0 && <p>There is no replay yet.</p>}
      {replays.data !== undefined && replays.data.length > 0 && (
        <table>
          <thead>
            <tr>
              <th>Replay</th>
              <th>Asked at</th>
              <th>Task handler</th>
              <th>Image</th>
              <th>Time range</th>
              <th>State</th>
              <th>Result</th>
            </tr>
          </thead>
          <tbody>
            {replays.data.map((replay) => (
              <tr key={replay.id}>
                <td>
                  <Link to={`/replays/${replay.id}`}>{replay.id}</Link>
                </td>
                <td>{localTime(replay.createdAt)}</td>
                <td>{replay.handler}</td>
                <td title={replay.image.digest}>
                  {replay.image.repository}:{replay.image.tag}
                  <br />
                  <small>{shortDigest(replay.image.digest)}</small>
                </td>
                <td>{timeRange(replay)}</td>
                <td className={`state ${replay.state}`}>{stateWords[replay.state]}</td>
                <td>{resultInShort(replay)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </>
  )
}

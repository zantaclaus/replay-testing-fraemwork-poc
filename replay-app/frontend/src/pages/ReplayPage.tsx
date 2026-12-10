import { useQuery } from '@tanstack/react-query'
import { Link, useParams } from 'react-router'
import { getReplay, hasEnded } from '../api.ts'
import type { Counts, Progress, Report } from '../api.ts'
import {
  count,
  duration,
  hourKey,
  localTime,
  share,
  stateWords,
  timeRange,
  verdictRows,
  verdictWord,
  verdictWords,
} from '../format.ts'

function VerdictTable({ counts }: { counts: Counts }) {
  return (
    <table>
      <thead>
        <tr>
          <th>Verdict</th>
          <th className="number">Runs</th>
          <th className="number">Share</th>
        </tr>
      </thead>
      <tbody>
        {verdictRows(counts).map((row) => (
          <tr key={row.verdict}>
            <td>{verdictWords[row.verdict]}</td>
            <td className="number">{count(row.runs)}</td>
            <td className="number">{share(row.runs, counts.runs)}</td>
          </tr>
        ))}
        <tr>
          <th>All recorded runs</th>
          <th className="number">{count(counts.runs)}</th>
          <th className="number" />
        </tr>
      </tbody>
    </table>
  )
}

function Pulling({ progress }: { progress: Progress }) {
  return (
    <section>
      <h2>Pulling data</h2>
      <p>
        {count(progress.hoursPulled)} of {count(progress.hoursTotal)} hours are in the App.
      </p>
      <progress value={progress.hoursPulled} max={progress.hoursTotal} />
    </section>
  )
}

function Replaying({ progress }: { progress: Progress }) {
  return (
    <section>
      <h2>Replaying</h2>
      <p>
        {count(progress.hoursReplayed)} of {count(progress.hoursTotal)} hours are replayed
        {progress.runsToReplay !== null &&
          `, ${count(progress.runsReplayed)} of ${count(progress.runsToReplay)} recorded runs`}
        .
      </p>
      <progress value={progress.runsReplayed} max={progress.runsToReplay ?? undefined} />
      {progress.soFar.runs > 0 && (
        <>
          <h3>The hours that are replayed so far</h3>
          <VerdictTable counts={progress.soFar} />
        </>
      )}
    </section>
  )
}

function ReportPart({ totals, report }: { totals: Counts; report: Report | null }) {
  return (
    <section>
      <h2>Report</h2>
      <VerdictTable counts={totals} />
      {report !== null && (
        <>
          <h3>Runs that are not a Match, by reason</h3>
          {report.groups.length === 0 && <p>Every recorded run is a Match.</p>}
          {report.groups.length > 0 && (
            <table>
              <thead>
                <tr>
                  <th>Verdict</th>
                  <th>Reason</th>
                  <th className="number">Runs</th>
                  <th className="number">Share</th>
                  <th>First hour</th>
                  <th>Last hour</th>
                </tr>
              </thead>
              <tbody>
                {report.groups.map((group) => (
                  <tr key={`${group.verdict} ${group.reasonKind} ${group.reason}`}>
                    <td>{verdictWord(group.verdict)}</td>
                    <td>
                      {group.reason}
                      <br />
                      <small>{group.reasonKind}</small>
                    </td>
                    <td className="number">{count(group.runs)}</td>
                    <td className="number">{(group.share * 100).toFixed(2)}%</td>
                    <td>{hourKey(group.firstHour)}</td>
                    <td>{hourKey(group.lastHour)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          <h3>Coverage</h3>
          <p>
            Verdict: {report.coverage.verdict}
            {report.coverage.why.length > 0 && ` (${report.coverage.why.join('; ')})`}.
            {report.coverage.measured &&
              ` The replay reached ${count(report.coverage.coveredLines)} of ${count(report.coverage.lines)} lines.`}
          </p>
          <p>
            <a href={report.page} target="_blank" rel="noreferrer">
              Open the full report
            </a>
          </p>
        </>
      )}
    </section>
  )
}

export default function ReplayPage() {
  const { id = '' } = useParams()
  const status = useQuery({
    queryKey: ['replay', id],
    queryFn: () => getReplay(id),
    // The page asks for the state every two seconds, and stops once the replay is done or failed.
    refetchInterval: (query) => (query.state.data && hasEnded(query.state.data.replay.state) ? false : 2000),
  })

  if (status.isPending) return <p>Loading the replay…</p>
  if (status.isError) return <p className="error">{status.error.message}</p>

  const { replay, ahead, progress, report } = status.data
  return (
    <>
      <h1>Replay {replay.id}</h1>
      <p>
        State: <strong className={`state ${replay.state}`}>{stateWords[replay.state]}</strong>
      </p>
      <p>
        <Link to={`/new?again=${encodeURIComponent(replay.id)}`}>Replay again</Link>
      </p>
      <dl>
        <dt>Task handler</dt>
        <dd>{replay.handler}</dd>
        <dt>Image</dt>
        <dd>
          {replay.image.repository}:{replay.image.tag}
          <br />
          <small>{replay.image.digest}</small>
        </dd>
        <dt>Time range</dt>
        <dd>{timeRange(replay)}</dd>
        <dt>Asked at</dt>
        <dd>{localTime(replay.createdAt)}</dd>
        {replay.startedAt !== null && (
          <>
            <dt>Started at</dt>
            <dd>{localTime(replay.startedAt)}</dd>
          </>
        )}
        {replay.finishedAt !== null && (
          <>
            <dt>Ended at</dt>
            <dd>
              {localTime(replay.finishedAt)}
              {replay.startedAt !== null && ` (after ${duration(replay.startedAt, replay.finishedAt)})`}
            </dd>
          </>
        )}
      </dl>

      {replay.state === 'queued' && (
        <section>
          <h2>Queued</h2>
          <p>
            One replay runs at a time.{' '}
            {ahead === null || ahead === 0
              ? 'This one starts next.'
              : `${count(ahead)} ${ahead === 1 ? 'replay runs' : 'replays run'} before this one.`}
          </p>
        </section>
      )}
      {replay.state === 'pulling' && progress !== null && <Pulling progress={progress} />}
      {replay.state === 'replaying' && progress !== null && <Replaying progress={progress} />}
      {replay.state === 'failed' && (
        <section>
          <h2>Failed</h2>
          <p className="error">{replay.failure}</p>
        </section>
      )}
      {replay.state === 'done' && replay.totals !== null && <ReportPart totals={replay.totals} report={report} />}

      {!hasEnded(replay.state) && (
        <p>
          <small>This page updates by itself. The replay goes on when you close the page.</small>
        </p>
      )}
    </>
  )
}

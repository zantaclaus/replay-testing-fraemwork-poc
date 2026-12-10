import { Link } from 'react-router'
import type { Replay } from '../api.ts'
import { count, digestEnds, percent, shortRange, shortTime } from '../format.ts'
import styles from './ReplaysTable.module.css'
import StateBadge from './StateBadge.tsx'
import VerdictCounts from './VerdictCounts.tsx'

// The state of a replay. A replay that runs also shows its hours so far: a bar, then the numbers.
function StateCell({ replay }: { replay: Replay }) {
  const hours = replay.hoursSoFar
  if (hours === null) return <StateBadge state={replay.state} />
  return (
    <div className={styles.stateWithHours}>
      <StateBadge state={replay.state} className={styles.badge} />
      <div className={styles.hours}>
        <div className={styles.track}>
          <div className={styles.fill} style={{ width: `${percent(hours.done, hours.of)}%` }} />
        </div>
        <span className={styles.hoursText}>
          {count(hours.done)}/{count(hours.of)} h
        </span>
      </div>
    </div>
  )
}

// All replays in a table, the newest first. A whole row is the link to the page of its replay.
export default function ReplaysTable({ replays }: { replays: Replay[] }) {
  // A time range belongs to the production zone, so the column names that zone. The other times are the reader's.
  const zone = replays[0]?.zone
  return (
    <div className={`card ${styles.card}`}>
      <table data-component="ReplaysTable" className={styles.table}>
        <thead>
          <tr>
            <th scope="col" style={{ width: '15%' }}>
              Replay id
            </th>
            <th scope="col" style={{ width: '12%' }}>
              Task handler
            </th>
            <th scope="col" style={{ width: '10%' }}>
              Image
            </th>
            <th scope="col" style={{ width: '15%' }}>
              {zone === undefined ? 'Time range' : `Time range (${zone})`}
            </th>
            <th scope="col" style={{ width: '12%' }}>
              State
            </th>
            <th scope="col" style={{ width: '15%' }}>
              Result in short
            </th>
            <th scope="col" style={{ width: '9%' }}>
              Started by
            </th>
            <th scope="col" style={{ width: '12%' }}>
              Started at
            </th>
          </tr>
        </thead>
        <tbody>
          {replays.map((replay) => (
            <tr key={replay.id}>
              <td>
                <Link to={`/replays/${replay.id}`} className={styles.rowLink}>
                  {replay.id}
                </Link>
              </td>
              <td>{replay.handler}</td>
              <td>
                <div className={styles.tag}>{replay.image.tag}</div>
                <div className={styles.digest}>{digestEnds(replay.image.digest)}</div>
              </td>
              <td className={styles.range}>{shortRange(replay.from, replay.to)}</td>
              <td>
                <StateCell replay={replay} />
              </td>
              {replay.state === 'done' && replay.totals !== null ? (
                <td>
                  <VerdictCounts counts={replay.totals} />
                </td>
              ) : (
                <td className={styles.none}>—</td>
              )}
              {replay.startedBy === null ? <td className={styles.none}>—</td> : <td>{replay.startedBy}</td>}
              <td className={styles.startedAt}>{shortTime(replay.createdAt)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

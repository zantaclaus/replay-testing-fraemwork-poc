import { Fragment } from 'react'
import type { ReportHour } from '../api.ts'
import { hourRow, hoursTotal } from '../report.ts'
import Breakable from './Breakable.tsx'
import styles from './HoursTable.module.css'
import { FailedIcon } from './icons.tsx'

// The seven columns of numbers, in their order.
const numbers = ['runs', 'notAMatch', 'sync', 'replay', 'raw', 'pack', 'peakHeap'] as const

// One row for each hour of the time range, and one last row for all hours together.
// An hour is an hour of the production zone, so the header names that zone.
export default function HoursTable({ hours, zone }: { hours: ReportHour[]; zone: string }) {
  const total = hoursTotal(hours)
  return (
    <table data-component="HoursTable" className={styles.hours}>
      <thead>
        <tr>
          <th scope="col" className={styles.hour}>
            {/* A long name of a zone goes on in the next line after a slash, and does not widen the column. */}
            Hour (<Breakable text={zone} after="/" />)
          </th>
          <th scope="col" className={styles.state}>
            State
          </th>
          <th scope="col" className={`${styles.number} ${styles.runs}`}>
            Runs
          </th>
          <th scope="col" className={`${styles.number} ${styles.notAMatch}`}>
            Not a Match
          </th>
          <th scope="col" className={`${styles.number} ${styles.sync}`}>
            Sync
          </th>
          <th scope="col" className={`${styles.number} ${styles.replay}`}>
            Replay
          </th>
          <th scope="col" className={`${styles.number} ${styles.raw}`}>
            Raw
          </th>
          <th scope="col" className={`${styles.number} ${styles.pack}`}>
            Pack
          </th>
          <th scope="col" className={`${styles.number} ${styles.peakHeap}`}>
            Peak heap
          </th>
        </tr>
      </thead>
      <tbody>
        {hours.map(hourRow).map((row) => (
          <Fragment key={row.key}>
            <tr className={row.failure === null ? undefined : styles.failedHour}>
              <th scope="row">{row.name}</th>
              <td>
                {row.done ? (
                  <span className={styles.done}>done</span>
                ) : (
                  <span className={styles.failed}>
                    <FailedIcon size={13} />
                    failed
                  </span>
                )}
              </td>
              {numbers.map((column) => (
                <td key={column} className={styles.number}>
                  {row[column]}
                </td>
              ))}
            </tr>
            {/* An hour that failed says why, in a row of its own under its numbers. */}
            {row.failure !== null && (
              <tr className={styles.why}>
                <td />
                <td colSpan={numbers.length + 1}>{`Reason: ${row.failure}`}</td>
              </tr>
            )}
          </Fragment>
        ))}
      </tbody>
      <tfoot>
        <tr>
          <th scope="row">{total.name}</th>
          <td className={total.state === 'all done' ? undefined : styles.someFailed}>{total.state}</td>
          {numbers.map((column) => (
            <td key={column} className={styles.number}>
              {total[column]}
            </td>
          ))}
        </tr>
      </tfoot>
    </table>
  )
}

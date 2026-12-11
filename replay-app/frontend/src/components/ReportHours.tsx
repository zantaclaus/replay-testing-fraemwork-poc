import type { ReportHour } from '../api.ts'
import HoursTable from './HoursTable.tsx'
import styles from './ReportHours.module.css'

// The tab Hours: what each hour of the time range held and cost.
export default function ReportHours({ hours, zone }: { hours: ReportHour[]; zone: string }) {
  return (
    <div>
      <p className={styles.note}>
        One hour is the unit of work: it is pulled, replayed, resumed and cleaned on its own.
      </p>
      <div className={`card ${styles.table}`}>
        <HoursTable hours={hours} zone={zone} />
      </div>
    </div>
  )
}

import type { Report } from '../api.ts'
import { lastSampleTime, sampledFor } from '../resources.ts'
import styles from './ReportResources.module.css'
import ResourceChart from './ResourceChart.tsx'
import SettingsList from './SettingsList.tsx'

// The tab Resources: what the replay cost in memory and disk over time, and the settings that it ran with.
export default function ReportResources({ report }: { report: Report }) {
  const sampled = report.resources.filter((series) => series.points.length > 0)
  const lastTime = lastSampleTime(sampled)
  return (
    <div>
      {/* The framework measures while it replays the runs. The time of the pull is not on these charts. */}
      <p className={styles.note}>
        {sampled.length > 0
          ? `${sampled[0].unit} over the ${sampledFor(lastTime)} of replaying, to compare a later change on cost as well as speed.`
          : 'The report has no samples of memory or disk.'}
      </p>
      {report.resources.length > 0 && (
        <div className={styles.charts}>
          {report.resources.map((series) => (
            <ResourceChart key={series.key} series={series} lastTime={lastTime} />
          ))}
        </div>
      )}
      <SettingsList settings={report.settings} />
    </div>
  )
}

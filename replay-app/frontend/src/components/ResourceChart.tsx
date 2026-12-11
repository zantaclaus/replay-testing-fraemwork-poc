import type { Series } from '../api.ts'
import { plot, resourceChart, timeLabels } from '../resources.ts'
import styles from './ResourceChart.module.css'

// One measure of the replay over time, like the memory of all JVMs: a line, its values at the left, its times
// below, and a dot on its peak. `lastTime` is the time that all charts of the report share, in seconds.
export default function ResourceChart({ series, lastTime }: { series: Series; lastTime: number }) {
  const chart = resourceChart(series, lastTime)
  return (
    <section data-component="ResourceChart" className={`card ${styles.card}`}>
      <div className={styles.head}>
        <h2 className="card-title">{series.title}</h2>
        {chart !== null && (
          <div className={styles.facts}>
            <span>
              Peak <strong className={styles.peak}>{chart.peak}</strong>
            </span>
            <span>{`Last ${chart.last}`}</span>
            <span>{chart.points}</span>
          </div>
        )}
      </div>
      {chart === null ? (
        <p className={styles.none}>The report has no sample of this measure.</p>
      ) : (
        <div className={styles.chart}>
          <div aria-hidden className={styles.values}>
            {chart.ticks.map((tick) => (
              <span key={tick.label} style={{ top: `${tick.top}%` }}>
                {tick.label}
              </span>
            ))}
          </div>
          <div className={styles.plotAndTimes}>
            <div role="img" aria-label={chart.label} className={styles.plot}>
              {chart.ticks.map((tick) => (
                <span
                  key={tick.label}
                  className={tick.base ? `${styles.grid} ${styles.base}` : styles.grid}
                  style={{ top: `${tick.top}%` }}
                />
              ))}
              {/* The picture is stretched to the width of the card. The line keeps its thickness. */}
              <svg
                viewBox={`0 0 ${plot.width} ${plot.height}`}
                preserveAspectRatio="none"
                width="100%"
                height={plot.height}
                aria-hidden
                className={styles.picture}
              >
                <path d={chart.line} className={styles.line} />
                {chart.alone !== '' && <path d={chart.alone} className={`${styles.line} ${styles.alone}`} />}
              </svg>
              <span className={styles.dot} style={{ left: `${chart.peakAt.left}%`, top: `${chart.peakAt.top}%` }} />
            </div>
            <div aria-hidden className={styles.times}>
              {timeLabels(lastTime).map((label) => (
                <span key={label.text} className={styles[label.at]} style={{ left: label.left }}>
                  {label.text}
                </span>
              ))}
            </div>
          </div>
        </div>
      )}
    </section>
  )
}

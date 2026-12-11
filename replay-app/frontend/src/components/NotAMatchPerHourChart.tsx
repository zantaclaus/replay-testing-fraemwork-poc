import type { Report } from '../api.ts'
import { count, plural, verdictWords } from '../format.ts'
import { axisValue, barTip, chartHeight, chartLabel, notAMatchChart } from '../report.ts'
import type { ChartBar, NotMatch, TabKey } from '../report.ts'
import styles from './NotAMatchPerHourChart.module.css'

// The parts of a bar, from the base line up. The legend names them in the same order.
const parts: NotMatch[] = ['mismatch', 'couldnt', 'expected']

// The bars of a long time range stay apart with a smaller gap.
function gap(bars: number): number {
  return bars > 36 ? 2 : 4
}

function Bar({ bar, top }: { bar: ChartBar; top: number }) {
  const shown = parts.filter((part) => bar[part] > 0)
  return (
    <div className={styles.column} title={barTip(bar)}>
      {shown.map((part, index) => (
        <span
          key={part}
          // Only the free end of a bar is round. A part with a few runs still shows.
          className={index === shown.length - 1 ? `${styles.part} ${styles[part]} ${styles.end}` : `${styles.part} ${styles[part]}`}
          style={{ height: Math.max(1, Number(((bar[part] / top) * chartHeight).toFixed(2))) }}
        />
      ))}
    </div>
  )
}

// The runs that are not a Match over the time range: one bar for each hour, or for each day of a long time range.
// The hours belong to the production zone, so the title names that zone.
export default function NotAMatchPerHourChart({
  report,
  zone,
  onOpen,
  className,
}: {
  report: Report
  zone: string
  onOpen: (tab: TabKey) => void
  className?: string
}) {
  const chart = notAMatchChart(report.hours)
  const { totals } = report
  const steps = chart.ticks.length - 1
  const columns = `repeat(${chart.bars.length}, minmax(0, 1fr))`
  return (
    <section
      data-component="NotAMatchPerHourChart"
      className={className === undefined ? `card ${styles.chart}` : `card ${styles.chart} ${className}`}
    >
      <div className={styles.head}>
        <div>
          <h2 className="card-title">{`Not a Match, per ${chart.per} (${zone})`}</h2>
          <div className={styles.sub}>{`${count(totals.runs - totals.match)} of ${plural(totals.runs, 'run')}`}</div>
        </div>
        <button type="button" className="link-button" onClick={() => onOpen('hours')}>
          Hours
        </button>
      </div>
      {chart.ticks.length > 0 && (
        <div className={styles.legend}>
          {parts.map((part) => (
            <span key={part} className={styles.legendItem}>
              <span className={`${styles.swatch} ${styles[part]}`} />
              {verdictWords[part]}
            </span>
          ))}
        </div>
      )}
      {chart.ticks.length === 0 ? (
        <p className={styles.none}>Every recorded run is a Match.</p>
      ) : (
        <div className={styles.body}>
          <div aria-hidden className={styles.axis}>
            {chart.ticks.map((tick, index) => (
              <span key={tick} style={{ top: (index * chartHeight) / steps - 7 }}>
                {axisValue(tick, chart.ticks[0])}
              </span>
            ))}
          </div>
          <div className={styles.plotColumn}>
            <div
              role="img"
              aria-label={chartLabel(chart)}
              className={styles.plot}
              style={{ height: chartHeight, backgroundSize: `100% ${chartHeight / steps}px` }}
            >
              <div className={styles.bars} style={{ gridTemplateColumns: columns, gap: gap(chart.bars.length) }}>
                {chart.bars.map((bar) => (
                  <Bar key={bar.key} bar={bar} top={chart.ticks[0]} />
                ))}
              </div>
            </div>
            <div aria-hidden className={styles.labels} style={{ gridTemplateColumns: columns }}>
              {chart.labels.map((label) => (
                <span key={label.at} style={{ gridColumn: `${label.at + 1} / span ${label.span}` }}>
                  {label.text}
                  {label.day !== null && <span className={styles.day}>{label.day}</span>}
                </span>
              ))}
            </div>
          </div>
        </div>
      )}
    </section>
  )
}

import { dayHours } from '../newReplay.ts'
import type { RangeFields } from '../newReplay.ts'
import form from './form.module.css'
import { InfoIcon } from './icons.tsx'
import StepCard from './StepCard.tsx'
import styles from './TimeRangePicker.module.css'

// One end of the time range: a date and an hour. `word` is Start or End.
function End({
  word,
  zone,
  date,
  hour,
  lastDay,
  onDate,
  onHour,
}: {
  word: string
  zone: string | undefined
  date: string
  hour: string
  lastDay: string | undefined
  onDate: (date: string) => void
  onHour: (hour: string) => void
}) {
  return (
    <div className={styles.end}>
      <span className={styles.word}>{zone === undefined ? word : `${word} (${zone})`}</span>
      <div className={styles.fields}>
        <label className={styles.date}>
          <span className={form.hidden}>{word} date</span>
          <input
            className={`${form.field} ${styles.dateField}`}
            type="date"
            max={lastDay}
            value={date}
            onChange={(event) => onDate(event.target.value)}
          />
        </label>
        <label>
          <span className={form.hidden}>{word} hour</span>
          <select
            className={`${form.field} ${styles.hourField}`}
            value={hour}
            onChange={(event) => onHour(event.target.value)}
          >
            <option value="">Hour</option>
            {dayHours.map((option) => (
              <option key={option} value={option}>
                {option}:00
              </option>
            ))}
          </select>
        </label>
      </div>
    </div>
  )
}

// Step 3 of New replay: the start and the end of the time range, each a date and a full hour.
// The times are in the production zone, and `zone` names it. `lastDay` is today in that zone.
export default function TimeRangePicker({
  fields,
  zone,
  lastDay,
  reached,
  onChange,
}: {
  fields: RangeFields
  zone: string | undefined
  lastDay: string | undefined
  reached: boolean
  onChange: (fields: RangeFields) => void
}) {
  return (
    <StepCard name="TimeRangePicker" number={3} title="Time range" reached={reached}>
      <div className={styles.ends}>
        <End
          word="Start"
          zone={zone}
          date={fields.startDate}
          hour={fields.startHour}
          lastDay={lastDay}
          onDate={(startDate) => onChange({ ...fields, startDate })}
          onHour={(startHour) => onChange({ ...fields, startHour })}
        />
        <End
          word="End"
          zone={zone}
          date={fields.endDate}
          hour={fields.endHour}
          lastDay={lastDay}
          onDate={(endDate) => onChange({ ...fields, endDate })}
          onHour={(endHour) => onChange({ ...fields, endHour })}
        />
      </div>
      <div className={styles.note}>
        <InfoIcon size={16} className={styles.noteIcon} />
        <span>Hours that the app does not have yet are pulled first. This can take hours.</span>
      </div>
    </StepCard>
  )
}

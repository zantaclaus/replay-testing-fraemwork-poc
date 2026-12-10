import type { Group } from '../api.ts'
import { count, plural, share, verdictWord } from '../format.ts'
import { groupHours } from '../report.ts'
import GroupDetails from './GroupDetails.tsx'
import styles from './GroupRow.module.css'
import { ChevronIcon } from './icons.tsx'
import VerdictName from './VerdictName.tsx'

// One group of runs that share a verdict and a reason. The row opens and closes its details.
export default function GroupRow({
  group,
  runs,
  days,
  settings,
  open,
  onToggle,
}: {
  group: Group
  // All recorded runs of the replay: the share of the group is a part of them.
  runs: number
  // Whether the time range has more than one day. Then an hour is named with its day.
  days: boolean
  settings: Record<string, string>
  open: boolean
  onToggle: () => void
}) {
  const ofAll = share(group.runs, runs)
  const hours = groupHours(group, days)
  const [from, to] = hours.split(' → ')
  return (
    <div data-component="GroupRow" className={styles.row}>
      <button
        type="button"
        aria-expanded={open}
        // The header of the list is not read out, so the row names its own numbers. An arrow is not read out well.
        aria-label={`${verdictWord(group.verdict)}: ${group.reason}, ${group.reasonKind}. ${plural(group.runs, 'run')}, ${ofAll} of all runs. Hours ${hours.replace(' → ', ' to ')}.`}
        className={open ? `${styles.toggle} ${styles.open}` : styles.toggle}
        onClick={onToggle}
      >
        <VerdictName verdict={group.verdict} size={14} className={styles.verdict} />
        <span className={styles.reason}>
          <span className={styles.text}>{group.reason}</span>
          <span className={styles.kind}>{group.reasonKind}</span>
        </span>
        <span className={styles.number}>{count(group.runs)}</span>
        <span className={styles.number}>{ofAll}</span>
        {/* With days the hours can need two lines. Then the line breaks after the arrow, not inside a time. */}
        <span className={styles.hours}>
          {to === undefined ? (
            from
          ) : (
            <>
              <span className={styles.keep}>{`${from} →`}</span> <span className={styles.keep}>{to}</span>
            </>
          )}
        </span>
        <ChevronIcon size={16} className={open ? `${styles.arrow} ${styles.turned}` : styles.arrow} />
      </button>
      {open && <GroupDetails group={group} settings={settings} />}
    </div>
  )
}

import type { ReplayState } from '../api.ts'
import { stateWords } from '../format.ts'
import { FailedIcon } from './icons.tsx'
import styles from './StateBadge.module.css'

type Props = {
  state: ReplayState
  // The badge in the header of a replay: a little taller, and its dot pulses while the replay runs.
  header?: boolean
  className?: string
}

// The state of a replay as a pill: a sign, then the word. The sign differs by state, so colour is not the only cue.
export default function StateBadge({ state, header = false, className }: Props) {
  const classes = [styles.badge, styles[state], header ? styles.header : undefined, className]
    .filter((name) => name !== undefined)
    .join(' ')
  return (
    <span data-component="StateBadge" className={classes}>
      {state === 'failed' ? <FailedIcon size={13} /> : <span className={styles.sign} />}
      {stateWords[state]}
    </span>
  )
}

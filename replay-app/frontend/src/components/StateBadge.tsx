import type { ReplayState } from '../api.ts'
import { stateWords } from '../format.ts'
import { FailedIcon } from './icons.tsx'
import styles from './StateBadge.module.css'

// The state of a replay as a pill: a sign, then the word. The sign differs by state, so colour is not the only cue.
export default function StateBadge({ state, className }: { state: ReplayState; className?: string }) {
  const classes = [styles.badge, styles[state], className].filter((name) => name !== undefined).join(' ')
  return (
    <span data-component="StateBadge" className={classes}>
      {state === 'failed' ? <FailedIcon size={13} /> : <span className={styles.sign} />}
      {stateWords[state]}
    </span>
  )
}

import { stateWords } from '../format.ts'
import { phaseSteps } from '../replay.ts'
import type { OpenState } from '../replay.ts'
import { NextIcon } from './icons.tsx'
import styles from './PhaseSteps.module.css'

// The steps of a replay in a row: Queued, Pulling data, Replaying, Done. The step of the replay stands out.
export default function PhaseSteps({ state }: { state: OpenState }) {
  const steps = phaseSteps(state)
  return (
    <ol data-component="PhaseSteps" aria-label="Progress" className={styles.steps}>
      {steps.map((step, index) => (
        <li key={step.phase} className={styles.step} aria-current={step.at === 'current' ? 'step' : undefined}>
          <span className={`${styles.pill} ${styles[step.at]}`}>
            {/* A step that is passed has a check mark, the others have their number. */}
            <span className={styles.mark} aria-hidden>
              {step.at === 'passed' ? '✓' : index + 1}
            </span>
            {stateWords[step.phase]}
          </span>
          {index < steps.length - 1 && <NextIcon size={14} className={styles.next} />}
        </li>
      ))}
    </ol>
  )
}

import type { ReactNode } from 'react'
import styles from './StepCard.module.css'

// One numbered step of the page New replay: a card with the number and the title of the step.
// The number is grey until the user has reached the step. `name` is the name of the part in the design.
export default function StepCard({
  name,
  number,
  title,
  reached,
  children,
}: {
  name: string
  number: number
  title: string
  reached: boolean
  children: ReactNode
}) {
  return (
    <fieldset data-component={name} className={`card ${styles.step}`}>
      <legend className={styles.legend}>
        <span className={reached ? styles.number : `${styles.number} ${styles.notReached}`}>{number}</span>
        {title}
      </legend>
      <div className={styles.content}>{children}</div>
    </fieldset>
  )
}

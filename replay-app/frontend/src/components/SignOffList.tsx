import type { Report } from '../api.ts'
import { signOff } from '../report.ts'
import { SignOffIcon } from './icons.tsx'
import styles from './SignOffList.module.css'

// What a reviewer must know before the new code replaces the old one: one fact on each line, with its mark.
export default function SignOffList({ report, className }: { report: Report; className?: string }) {
  return (
    <section
      data-component="SignOffList"
      className={className === undefined ? `card ${styles.list}` : `card ${styles.list} ${className}`}
    >
      <h2 className={`card-title ${styles.title}`}>Sign-off</h2>
      <ul className={styles.items}>
        {signOff(report).map((item) => (
          <li key={item.fact} className={styles.item}>
            <span className={`${styles.mark} ${styles[item.mark]}`}>
              <SignOffIcon mark={item.mark} size={12} />
            </span>
            <div className={styles.text}>
              <div className={styles.fact}>{item.fact}</div>
              <div className={styles.detail}>{item.detail}</div>
            </div>
          </li>
        ))}
      </ul>
    </section>
  )
}

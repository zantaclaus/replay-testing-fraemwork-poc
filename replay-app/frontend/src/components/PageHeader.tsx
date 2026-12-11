import type { ReactNode } from 'react'
import { count as formatCount } from '../format.ts'
import styles from './PageHeader.module.css'

// The title of a page, with the action of the page at the right. `count` is how many things the page lists.
export default function PageHeader({ title, count, children }: { title: string; count?: number; children?: ReactNode }) {
  const heading = <h1 className={styles.title}>{title}</h1>
  return (
    <div data-component="PageHeader" className={styles.header}>
      {count === undefined ? (
        heading
      ) : (
        <div className={styles.titleWithCount}>
          {heading}
          <span className={styles.count}>{formatCount(count)}</span>
        </div>
      )}
      {children}
    </div>
  )
}

import { useId } from 'react'
import { Link } from 'react-router'
import type { Image } from '../api.ts'
import { hourCount, rangeTime, shortDigest } from '../format.ts'
import type { Range } from '../newReplay.ts'
import styles from './StartBar.module.css'

// The end of New replay: what the user picked, the button Start, and one line that says what is still missing.
// `failure` is why the App refused to start the replay.
export default function StartBar({
  image,
  handler,
  range,
  zone,
  hint,
  failure,
  canStart,
  onStart,
}: {
  image: Image | null
  handler: string | null
  range: Range | null
  zone: string | undefined
  hint: string
  failure: string | null
  canStart: boolean
  onStart: () => void
}) {
  // A screen reader reads the line under Start together with the button.
  const hintId = useId()
  return (
    <aside data-component="StartBar" className={`card ${styles.bar}`}>
      <h2 className={styles.title}>Summary</h2>
      <dl className={styles.summary}>
        <div>
          <dt className={styles.term}>Image</dt>
          <dd className={styles.value}>{image === null ? 'Not picked' : image.repository}</dd>
          {image !== null && <dd className={styles.imageDetail}>{`${image.tag} · ${shortDigest(image.digest)}`}</dd>}
        </div>
        <div>
          <dt className={styles.term}>Task handler</dt>
          <dd className={styles.value}>{handler ?? 'Not picked'}</dd>
        </div>
        <div>
          <dt className={styles.term}>{zone === undefined ? 'Time range' : `Time range (${zone})`}</dt>
          <dd className={styles.value}>{range === null ? 'Not set' : rangeTime(range.from)}</dd>
          {range !== null && (
            <dd className={styles.rangeDetail}>{`to ${rangeTime(range.to)} · ${hourCount(range.hours)}`}</dd>
          )}
        </div>
      </dl>
      <button className={styles.start} type="button" disabled={!canStart} aria-describedby={hintId} onClick={onStart}>
        Start
      </button>
      {failure === null ? (
        <p id={hintId} className={styles.hint}>
          {hint}
        </p>
      ) : (
        <p id={hintId} className={`${styles.hint} ${styles.failure}`} role="alert">
          {failure}
        </p>
      )}
      <Link to="/" className={styles.cancel}>
        Cancel
      </Link>
    </aside>
  )
}

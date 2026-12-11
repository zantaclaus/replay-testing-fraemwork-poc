import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router'
import { hasEnded, refreshMs } from '../api.ts'
import type { Replay } from '../api.ts'
import { copyText } from '../clipboard.ts'
import { fullTime, hourCount, rangeTime, shortDigest } from '../format.ts'
import type { TabKey } from '../report.ts'
import { LinkIcon, LogoIcon } from './icons.tsx'
import styles from './ReplayHeader.module.css'
import StateBadge from './StateBadge.tsx'

// How long the button says what happened to the link, before it reads "Copy link" again.
const copiedMs = 1600

// Where the page is: under Replays, at one replay id. A page that has no replay to show uses it alone.
export function ReplayBreadcrumb({ id }: { id: string }) {
  return (
    <nav aria-label="Breadcrumb" className={styles.crumbs}>
      <Link to="/">Replays</Link>
      <span aria-hidden>/</span>
      <span className={styles.crumbId}>{id}</span>
    </nav>
  )
}

// Copies the address of the page of a replay, and says so for a moment.
// The address keeps the open tab of the report, so that a colleague lands on the same tab.
function CopyLinkButton({ id, tab }: { id: string; tab: TabKey | null }) {
  // null: nothing to tell. true: the address is on the clipboard. false: the browser did not copy it.
  const [copied, setCopied] = useState<boolean | null>(null)
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  const shown = useRef(true)
  useEffect(() => {
    shown.current = true
    return () => {
      shown.current = false
      clearTimeout(timer.current)
    }
  }, [])

  async function copy() {
    // The whole address, so that the link opens for a colleague who pastes it.
    const address = new URL(`/replays/${encodeURIComponent(id)}`, window.location.origin)
    if (tab !== null && tab !== 'overview') address.searchParams.set('tab', tab)
    const done = await copyText(address.href)
    if (!shown.current) return
    setCopied(done)
    clearTimeout(timer.current)
    timer.current = setTimeout(() => setCopied(null), copiedMs)
  }

  return (
    <button type="button" className={`${styles.button} ${styles.copy}`} onClick={() => void copy()}>
      <LinkIcon size={15} />
      <span aria-live="polite">{copied === null ? 'Copy link' : copied ? 'Copied' : 'Could not copy'}</span>
    </button>
  )
}

// The top of the page of one replay: its id and state, the two buttons, and what was asked for.
// `tab` is the open tab of the report, when the page shows a report.
export default function ReplayHeader({ replay, tab }: { replay: Replay; tab: TabKey | null }) {
  return (
    <section data-component="ReplayHeader" className={styles.header}>
      <ReplayBreadcrumb id={replay.id} />
      <div className={styles.top}>
        <div className={styles.title}>
          <h1 className={styles.id}>{replay.id}</h1>
          <StateBadge state={replay.state} header />
          {!hasEnded(replay.state) && <span className={styles.updates}>{`Updates every ${refreshMs / 1000} s`}</span>}
        </div>
        <div className={styles.actions}>
          <CopyLinkButton id={replay.id} tab={tab} />
          <Link to={`/new?again=${encodeURIComponent(replay.id)}`} className={`${styles.button} ${styles.again}`}>
            <LogoIcon size={15} strokeWidth={1.8} />
            Replay again
          </Link>
        </div>
      </div>
      <dl className={`card ${styles.facts}`}>
        <div>
          <dt>Task handler</dt>
          <dd>{replay.handler}</dd>
        </div>
        <div>
          <dt>Image</dt>
          <dd>{`${replay.image.repository}:${replay.image.tag}`}</dd>
          <dd className={`${styles.more} ${styles.digest}`}>{shortDigest(replay.image.digest)}</dd>
        </div>
        <div>
          {/* A time range belongs to the production zone, so the label names that zone. */}
          <dt>{`Time range (${replay.zone})`}</dt>
          <dd>{`${rangeTime(replay.from)} → ${rangeTime(replay.to)}`}</dd>
          <dd className={styles.more}>{hourCount(replay.hours)}</dd>
        </div>
        <div>
          <dt>Started</dt>
          <dd>{replay.startedBy ?? '—'}</dd>
          <dd className={styles.more}>{fullTime(replay.createdAt)}</dd>
        </div>
      </dl>
    </section>
  )
}

import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router'
import { getSettings } from '../api.ts'
import { initials } from '../format.ts'
import styles from './AppTopBar.module.css'
import { LogoIcon } from './icons.tsx'

// The bar at the top of every page: the sign of the App, the link to the replays, and the user.
// `active` says which link is the page the user is on. Every screen of the App belongs to "replays".
export default function AppTopBar({ active }: { active: 'replays' | 'none' }) {
  // The user does not change while the pages are open, so the App is asked once.
  const settings = useQuery({ queryKey: ['settings'], queryFn: getSettings, staleTime: Infinity })
  const user = settings.data?.user.name

  return (
    <header data-component="AppTopBar" className={styles.bar}>
      <div className={styles.inner}>
        <div className={styles.left}>
          <Link to="/" className={styles.brand}>
            <span className={styles.logo}>
              <LogoIcon size={16} strokeWidth={1.9} />
            </span>
            <span className={styles.wordmark}>Replay</span>
          </Link>
          <nav aria-label="Main" className={styles.nav}>
            <Link to="/" className={styles.navLink} aria-current={active === 'replays' ? 'page' : undefined}>
              Replays
            </Link>
          </nav>
        </div>
        {user !== undefined && (
          <div className={styles.user}>
            <span className={styles.avatar} aria-hidden>
              {initials(user)}
            </span>
            <span className={styles.userName}>{user}</span>
          </div>
        )}
      </div>
    </header>
  )
}

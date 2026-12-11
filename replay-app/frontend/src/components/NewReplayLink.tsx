import { Link } from 'react-router'
import { PlusIcon } from './icons.tsx'

// The button "New replay". It is a link, because it only opens the page New replay.
export default function NewReplayLink({ className }: { className?: string }) {
  return (
    <Link to="/new" className={className === undefined ? 'primary-button' : `primary-button ${className}`}>
      <PlusIcon size={16} />
      New replay
    </Link>
  )
}

import { Link, Route, Routes } from 'react-router'
import NewReplayPage from './pages/NewReplayPage.tsx'
import ReplayPage from './pages/ReplayPage.tsx'
import ReplaysPage from './pages/ReplaysPage.tsx'

// The three pages of the App. The page of one replay has the replay id in its address.
export default function App() {
  return (
    <>
      <header>
        <strong>Replay App</strong>
        <nav>
          <Link to="/">Replays</Link>
          <Link to="/new">New replay</Link>
        </nav>
      </header>
      <main>
        <Routes>
          <Route path="/" element={<ReplaysPage />} />
          <Route path="/new" element={<NewReplayPage />} />
          <Route path="/replays/:id" element={<ReplayPage />} />
          <Route path="*" element={<p>There is no page at this address.</p>} />
        </Routes>
      </main>
    </>
  )
}

import { Outlet, Route, Routes } from 'react-router'
import AppTopBar from './components/AppTopBar.tsx'
import NewReplayPage from './pages/NewReplayPage.tsx'
import ReplayPage from './pages/ReplayPage.tsx'
import ReplaysPage from './pages/ReplaysPage.tsx'

// Every page sits under the top bar.
function Shell({ active }: { active: 'replays' | 'none' }) {
  return (
    <>
      <AppTopBar active={active} />
      <Outlet />
    </>
  )
}

// The three pages of the App. The page of one replay has the replay id in its address.
export default function App() {
  return (
    <Routes>
      <Route element={<Shell active="replays" />}>
        <Route path="/" element={<ReplaysPage />} />
        <Route path="/new" element={<NewReplayPage />} />
        <Route path="/replays/:id" element={<ReplayPage />} />
      </Route>
      <Route element={<Shell active="none" />}>
        {/* The design has no page for this. Its plain styles are in styles/plain.css. */}
        <Route
          path="*"
          element={
            <main className="plain">
              <p>There is no page at this address.</p>
            </main>
          }
        />
      </Route>
    </Routes>
  )
}

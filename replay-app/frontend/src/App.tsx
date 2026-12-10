import type { ReactNode } from 'react'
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

// A page that does not have the designed look yet. Its plain styles are in styles/plain.css.
function Plain({ children }: { children: ReactNode }) {
  return <main className="plain">{children}</main>
}

// The three pages of the App. The page of one replay has the replay id in its address.
export default function App() {
  return (
    <Routes>
      <Route element={<Shell active="replays" />}>
        <Route path="/" element={<ReplaysPage />} />
        <Route
          path="/new"
          element={
            <Plain>
              <NewReplayPage />
            </Plain>
          }
        />
        <Route
          path="/replays/:id"
          element={
            <Plain>
              <ReplayPage />
            </Plain>
          }
        />
      </Route>
      <Route element={<Shell active="none" />}>
        <Route
          path="*"
          element={
            <Plain>
              <p>There is no page at this address.</p>
            </Plain>
          }
        />
      </Route>
    </Routes>
  )
}

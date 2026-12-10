import { screen, waitFor } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { renderInApp, stubApi } from '../test/render.tsx'
import { sampleSettings } from '../test/sample.ts'
import AppTopBar from './AppTopBar.tsx'

describe('AppTopBar', () => {
  it('shows the name of the App and the user, with the first letters of the name', async () => {
    stubApi({ '/api/settings': sampleSettings })
    renderInApp(<AppTopBar active="replays" />)

    expect(await screen.findByText('Alex Tan')).toBeTruthy()
    expect(screen.getByText('AT').getAttribute('aria-hidden')).toBe('true')
    expect(screen.getByText('Replay')).toBeTruthy()
    expect(document.querySelectorAll('[data-component="AppTopBar"]')).toHaveLength(1)
  })

  it('marks Replays as the current page on every screen of the replays', () => {
    stubApi({ '/api/settings': sampleSettings })
    renderInApp(<AppTopBar active="replays" />)

    const link = screen.getByRole('link', { name: 'Replays' })
    expect(link.getAttribute('aria-current')).toBe('page')
    expect(link.getAttribute('href')).toBe('/')
    expect(screen.getByRole('navigation', { name: 'Main' })).toBeTruthy()
  })

  it('marks no link on a page that is not about replays', () => {
    stubApi({ '/api/settings': sampleSettings })
    renderInApp(<AppTopBar active="none" />)

    expect(screen.getByRole('link', { name: 'Replays' }).hasAttribute('aria-current')).toBe(false)
  })

  it('shows no user when the App does not tell who it is', async () => {
    const fetched = stubApi({ '/api/settings': { status: 500, message: 'The App failed' } })
    renderInApp(<AppTopBar active="replays" />)

    await waitFor(() => expect(fetched).toHaveBeenCalled())
    expect(screen.queryByText('Alex Tan')).toBeNull()
    expect(screen.getByRole('link', { name: 'Replays' })).toBeTruthy()
  })
})

import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { Route, Routes, useLocation } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Replay } from '../api.ts'
import { renderInApp, stubApi } from '../test/render.tsx'
import {
  sampleAgainId,
  sampleHandlers,
  sampleImages,
  sampleNow,
  sampleReplays,
  sampleSettings,
  sampleStatus,
} from '../test/sample.ts'
import NewReplayPage from './NewReplayPage.tsx'

// The page that a new replay opens. Here it only shows its address.
function Elsewhere() {
  const location = useLocation()
  return <p>Now at {location.pathname}</p>
}

function renderPage(path = '/new') {
  return renderInApp(
    <Routes>
      <Route path="/new" element={<NewReplayPage />} />
      <Route path="*" element={<Elsewhere />} />
    </Routes>,
    path,
  )
}

// The App with the sample data of the design. `more` adds or replaces answers.
function stubApp(more: Parameters<typeof stubApi>[0] = {}) {
  return stubApi({
    '/api/settings': sampleSettings,
    '/api/images': sampleImages,
    '/api/handlers': (url: URL) => sampleHandlers(url.searchParams.get('image') ?? ''),
    [`/api/replays/${sampleAgainId}`]: sampleStatus(sampleAgainId),
    ...more,
  })
}

function part(name: string): HTMLElement {
  const found = document.querySelector<HTMLElement>(`[data-component="${name}"]`)
  if (found === null) throw new Error(`the page has no ${name}`)
  return found
}

// The rows of the list of images, as the texts of their four columns.
async function imageRows(): Promise<string[][]> {
  const group = await screen.findByRole('radiogroup', { name: 'Image' })
  await within(group).findAllByRole('radio')
  return Array.from(group.querySelectorAll('label')).map((row) =>
    Array.from(row.querySelectorAll('span:not([aria-hidden])')).map((cell) => cell.textContent),
  )
}

async function pickImage(tag: string) {
  const group = await screen.findByRole('radiogroup', { name: 'Image' })
  fireEvent.click(await within(group).findByRole('radio', { name: new RegExp(tag) }))
}

async function pickHandler(name: string) {
  const group = await screen.findByRole('radiogroup', { name: 'Task handler' })
  fireEvent.click(within(group).getByRole('radio', { name }))
}

function setRange(start: [string, string], end: [string, string]) {
  fireEvent.change(screen.getByLabelText('Start date'), { target: { value: start[0] } })
  fireEvent.change(screen.getByLabelText('Start hour'), { target: { value: start[1] } })
  fireEvent.change(screen.getByLabelText('End date'), { target: { value: end[0] } })
  fireEvent.change(screen.getByLabelText('End hour'), { target: { value: end[1] } })
}

// The summary of the Start bar: each term with the lines under it.
function summary(): Record<string, string[]> {
  const entries = Array.from(part('StartBar').querySelectorAll('dl > div')).map((entry) => [
    entry.querySelector('dt')?.textContent ?? '',
    Array.from(entry.querySelectorAll('dd')).map((line) => line.textContent),
  ])
  return Object.fromEntries(entries)
}

function hint(): string {
  return part('StartBar').querySelector('p')?.textContent ?? ''
}

function startButton(): HTMLButtonElement {
  return within(part('StartBar')).getByRole('button', { name: 'Start' }) as HTMLButtonElement
}

// The replay that the App makes for a Start.
const started: Replay = { ...sampleReplays[0], id: '20261210-101500-4a7e' }

beforeEach(() => {
  // The time of the frames. Only the clock is set: timers still run.
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date(sampleNow))
})

afterEach(() => {
  vi.useRealTimers()
})

describe('NewReplayPage with the sample data of the design', () => {
  it('lists the images of the App in its order, each with name, tag, push time and short digest', async () => {
    stubApp()
    renderPage()

    expect(await imageRows()).toEqual([
      ['backend/task-service', 'main-7d3c0e5', '10 Dec 2026, 08:42', 'sha256:c41a…2e9b'],
      ['backend/task-service', 'main-a83d0e2', '9 Dec 2026, 14:05', 'sha256:41c0…9a7e'],
      ['backend/notify-service', 'main-5e81c2a', '8 Dec 2026, 13:30', 'sha256:d93b…4c10'],
      ['backend/task-service', 'main-1c7b5f9', '5 Dec 2026, 11:20', 'sha256:e58d…07b2'],
      ['backend/task-service', 'main-4f2a91c', '2 Dec 2026, 08:40', 'sha256:7b1e…c93d'],
    ])
    expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('New replay')
  })

  it('picks nothing for the user', async () => {
    stubApp()
    renderPage()
    await imageRows()

    expect(screen.getAllByRole('radio').filter((radio) => (radio as HTMLInputElement).checked)).toEqual([])
    expect(within(part('TaskHandlerPicker')).getByText('Pick an image first. The list comes from the image.')).toBeTruthy()
    expect(summary()).toEqual({ Image: ['Not picked'], 'Task handler': ['Not picked'], 'Time range (UTC)': ['Not set'] })
    expect(hint()).toBe('Pick an image.')
    expect(startButton().disabled).toBe(true)
  })

  it('keeps the names of the parts of the design', async () => {
    stubApp()
    renderPage()
    await imageRows()

    expect(part('ImagePicker').querySelector('legend')?.textContent).toBe('1Image')
    expect(part('TaskHandlerPicker').querySelector('legend')?.textContent).toBe('2Task handler')
    expect(part('TimeRangePicker').querySelector('legend')?.textContent).toBe('3Time range')
    expect(within(part('StartBar')).getByRole('heading', { level: 2 }).textContent).toBe('Summary')
  })

  it('goes back to Replays with the link at the top and with Cancel', async () => {
    stubApp()
    renderPage()
    await imageRows()

    expect(screen.getByRole('link', { name: 'Replays' }).getAttribute('href')).toBe('/')
    expect(screen.getByRole('link', { name: 'Cancel' }).getAttribute('href')).toBe('/')
  })

  it('searches the images by name, tag or digest', async () => {
    stubApp()
    renderPage()
    await imageRows()
    const search = screen.getByRole('searchbox', { name: 'Search images' })
    expect(search.getAttribute('placeholder')).toBe('Search by name, tag or digest')

    fireEvent.change(search, { target: { value: 'notify' } })
    expect((await imageRows()).map((row) => row[1])).toEqual(['main-5e81c2a'])

    fireEvent.change(search, { target: { value: 'SHA256:41C0' } })
    expect((await imageRows()).map((row) => row[1])).toEqual(['main-a83d0e2'])

    fireEvent.change(search, { target: { value: 'zzz' } })
    expect(screen.queryAllByRole('radio')).toEqual([])
    expect(screen.getByText('No image matches this search.')).toBeTruthy()

    fireEvent.change(search, { target: { value: '' } })
    expect(await imageRows()).toHaveLength(5)
  })

  it('keeps the picked image when a search hides it', async () => {
    stubApp()
    renderPage()
    await pickImage('main-7d3c0e5')

    fireEvent.change(screen.getByRole('searchbox', { name: 'Search images' }), { target: { value: 'notify' } })

    expect(summary().Image).toEqual(['backend/task-service', 'main-7d3c0e5 · sha256:c41a…2e9b'])
  })

  it('asks the App for the task handlers of the picked image, and shows them as a single choice', async () => {
    const fetched = stubApp()
    renderPage()
    await pickImage('main-7d3c0e5')

    const group = await screen.findByRole('radiogroup', { name: 'Task handler' })
    expect(within(group).getAllByRole('radio').map((radio) => radio.closest('label')?.textContent)).toEqual([
      'order-pricing',
      'address-check',
      'invoice-reminder',
    ])
    expect(fetched.mock.calls.map(([input]) => String(input))).toContain(
      '/api/handlers?image=backend%2Ftask-service%3Amain-7d3c0e5',
    )
    expect(summary()).toEqual({
      Image: ['backend/task-service', 'main-7d3c0e5 · sha256:c41a…2e9b'],
      'Task handler': ['Not picked'],
      'Time range (UTC)': ['Not set'],
    })
    expect(hint()).toBe('Pick a task handler.')
    expect(startButton().disabled).toBe(true)
  })

  it('says so when the picked image has no task handler', async () => {
    stubApp()
    renderPage()
    await pickImage('main-5e81c2a')

    expect(await screen.findByText('This image has no task handler')).toBeTruthy()
    expect(screen.getByText('Pick another image.')).toBeTruthy()
    expect(screen.queryByRole('radiogroup', { name: 'Task handler' })).toBeNull()
    expect(hint()).toBe('This image has no task handler.')
    expect(startButton().disabled).toBe(true)
  })

  it('names the production zone at the time range, and takes no day after today in that zone', async () => {
    // 10 Dec 2026, 18:30 in UTC is 11 Dec, 01:30 in Bangkok.
    vi.setSystemTime(new Date('2026-12-10T18:30:00Z'))
    stubApp({ '/api/settings': { ...sampleSettings, zone: 'Asia/Bangkok' } })
    renderPage()
    await imageRows()

    await waitFor(() => expect(within(part('TimeRangePicker')).getByText('Start (Asia/Bangkok)')).toBeTruthy())
    expect(within(part('TimeRangePicker')).getByText('End (Asia/Bangkok)')).toBeTruthy()
    expect(Object.keys(summary())).toContain('Time range (Asia/Bangkok)')
    expect(screen.getByLabelText('Start date').getAttribute('max')).toBe('2026-12-11')
    expect(screen.getByLabelText('End date').getAttribute('max')).toBe('2026-12-11')

    // The hour from 01:00 is the current one there, so a time range can end at 01:00 and not at 02:00.
    await pickImage('main-7d3c0e5')
    await pickHandler('order-pricing')
    setRange(['2026-12-11', '00'], ['2026-12-11', '02'])
    expect(hint()).toBe('The time range must end before the current hour.')
    setRange(['2026-12-11', '00'], ['2026-12-11', '01'])
    expect(hint()).toBe('Ready to start.')
  })

  it('learns that an hour has passed while the page stays open', async () => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] })
    vi.setSystemTime(new Date('2026-12-10T10:59:30Z'))
    stubApp()
    renderPage()
    await pickImage('main-7d3c0e5')
    await pickHandler('order-pricing')
    setRange(['2026-12-10', '09'], ['2026-12-10', '11'])
    expect(hint()).toBe('The time range must end before the current hour.')

    act(() => {
      vi.advanceTimersByTime(60_000)
    })

    expect(hint()).toBe('Ready to start.')
    expect(startButton().disabled).toBe(false)
  })

  it('reads the line under Start together with the button', async () => {
    stubApp()
    renderPage()
    await imageRows()

    const line = part('StartBar').querySelector('p')
    expect(line?.id).toBeTruthy()
    expect(startButton().getAttribute('aria-describedby')).toBe(line?.id)
  })

  it('offers the hours 00:00 to 23:00 for both ends, and says that missing hours are pulled first', async () => {
    stubApp()
    renderPage()
    await imageRows()

    for (const name of ['Start hour', 'End hour']) {
      const options = within(screen.getByLabelText(name)).getAllByRole('option')
      expect(options.map((option) => option.textContent).slice(0, 3)).toEqual(['Hour', '00:00', '01:00'])
      expect(options).toHaveLength(25)
      expect(options[24].textContent).toBe('23:00')
    }
    expect(
      within(part('TimeRangePicker')).getByText(
        'Hours that the app does not have yet are pulled first. This can take hours.',
      ),
    ).toBeTruthy()
  })

  it('starts the replay and opens its page once all three steps are done', async () => {
    const fetched = stubApp({ '/api/replays': () => started })
    renderPage()
    await pickImage('main-7d3c0e5')
    await pickHandler('order-pricing')
    expect(hint()).toBe('Set a start and an end.')
    setRange(['2026-12-01', '00'], ['2026-12-02', '00'])

    expect(summary()).toEqual({
      Image: ['backend/task-service', 'main-7d3c0e5 · sha256:c41a…2e9b'],
      'Task handler': ['order-pricing'],
      'Time range (UTC)': ['1 Dec 2026, 00:00', 'to 2 Dec 2026, 00:00 · 24 hours'],
    })
    expect(hint()).toBe('Ready to start.')
    expect(startButton().disabled).toBe(false)

    fireEvent.click(startButton())

    expect(await screen.findByText('Now at /replays/20261210-101500-4a7e')).toBeTruthy()
    const posts = fetched.mock.calls.filter(([, init]) => init?.method === 'POST')
    expect(posts).toHaveLength(1)
    expect(String(posts[0][0])).toBe('/api/replays')
    expect(JSON.parse(String(posts[0][1]?.body))).toEqual({
      image: 'backend/task-service:main-7d3c0e5',
      handler: 'order-pricing',
      from: '2026-12-01T00:00',
      to: '2026-12-02T00:00',
    })
  })

  it('starts one replay when Start is pressed twice in a row', async () => {
    const fetched = stubApp({ '/api/replays': () => started })
    renderPage()
    await pickImage('main-7d3c0e5')
    await pickHandler('order-pricing')
    setRange(['2026-12-01', '00'], ['2026-12-02', '00'])

    const button = startButton()
    act(() => {
      button.click()
      button.click()
    })

    await screen.findByText('Now at /replays/20261210-101500-4a7e')
    expect(fetched.mock.calls.filter(([, init]) => init?.method === 'POST')).toHaveLength(1)
  })

  it('says 1 hour for a time range of one hour', async () => {
    stubApp()
    renderPage()
    await pickImage('main-7d3c0e5')
    await pickHandler('address-check')
    setRange(['2026-12-01', '09'], ['2026-12-01', '10'])

    expect(summary()['Time range (UTC)']).toEqual(['1 Dec 2026, 09:00', 'to 1 Dec 2026, 10:00 · 1 hour'])
    expect(hint()).toBe('Ready to start.')
  })

  it('does not start a time range that the App would refuse, and says why', async () => {
    const fetched = stubApp({ '/api/replays': () => started })
    renderPage()
    await pickImage('main-7d3c0e5')
    await pickHandler('order-pricing')

    setRange(['2026-12-03', '06'], ['2026-12-03', '06'])
    expect(hint()).toBe('The end must be after the start.')
    expect(summary()['Time range (UTC)']).toEqual(['Not set'])
    expect(startButton().disabled).toBe(true)

    setRange(['2026-11-20', '00'], ['2026-12-04', '01'])
    expect(hint()).toBe('The time range can be 14 days at most.')
    expect(startButton().disabled).toBe(true)

    // The specs run at 10:15, so the hour from 10:00 is not complete.
    setRange(['2026-12-10', '09'], ['2026-12-10', '11'])
    expect(hint()).toBe('The time range must end before the current hour.')
    expect(startButton().disabled).toBe(true)

    setRange(['2026-12-10', '09'], ['2026-12-10', '10'])
    expect(hint()).toBe('Ready to start.')
    expect(startButton().disabled).toBe(false)

    fireEvent.click(startButton())
    await screen.findByText('Now at /replays/20261210-101500-4a7e')
    expect(fetched.mock.calls.filter(([, init]) => init?.method === 'POST')).toHaveLength(1)
  })

  it('keeps the task handler when the user picks another image that has it', async () => {
    stubApp()
    renderPage()
    await pickImage('main-7d3c0e5')
    await pickHandler('address-check')
    await pickImage('main-a83d0e2')

    const group = await screen.findByRole('radiogroup', { name: 'Task handler' })
    await waitFor(() =>
      expect((within(group).getByRole('radio', { name: 'address-check' }) as HTMLInputElement).checked).toBe(true),
    )
    expect(summary()['Task handler']).toEqual(['address-check'])
  })

  it('shows why the App refused the start, until the user changes the form', async () => {
    const fetched = stubApp({
      '/api/replays': () => ({ status: 400, message: 'The time range must end before the current hour.' }),
    })
    renderPage()
    await pickImage('main-7d3c0e5')
    await pickHandler('order-pricing')
    setRange(['2026-12-01', '00'], ['2026-12-02', '00'])

    fireEvent.click(startButton())

    const alert = await within(part('StartBar')).findByRole('alert')
    expect(alert.textContent).toBe('The time range must end before the current hour.')
    expect(startButton().disabled).toBe(false)
    expect(screen.queryByText(/^Now at/)).toBeNull()

    // The user can press Start again: the App gets a second question.
    fireEvent.click(startButton())
    await waitFor(() => expect(fetched.mock.calls.filter(([, init]) => init?.method === 'POST')).toHaveLength(2))
    await within(part('StartBar')).findByRole('alert')

    fireEvent.change(screen.getByLabelText('End hour'), { target: { value: '01' } })
    expect(within(part('StartBar')).queryByRole('alert')).toBeNull()
    expect(hint()).toBe('Ready to start.')
  })

  it('shows a line while the App loads the images, and its message when it cannot give them', async () => {
    stubApp({ '/api/images': { status: 500, message: 'The registry cannot be read.' } })
    renderPage()

    expect(within(part('ImagePicker')).getByText('Loading the images…')).toBeTruthy()
    const alert = await within(part('ImagePicker')).findByRole('alert')
    expect(alert.textContent).toBe('The registry cannot be read.')
    expect(screen.queryByText('Loading the images…')).toBeNull()
    expect(hint()).toBe('Pick an image.')
  })

  it('says so when the registry holds no image', async () => {
    stubApp({ '/api/images': [] })
    renderPage()

    expect(await within(part('ImagePicker')).findByText('There is no image to replay.')).toBeTruthy()
    expect(screen.queryByText('No image matches this search.')).toBeNull()
  })

  it('shows the message of the App when it cannot find the task handlers of an image', async () => {
    stubApp({ '/api/handlers': { status: 500, message: 'The lister ended with exit code 1.' } })
    renderPage()
    await pickImage('main-7d3c0e5')

    const alert = await within(part('TaskHandlerPicker')).findByRole('alert')
    expect(alert.textContent).toBe('The lister ended with exit code 1.')
    expect(hint()).toBe('Pick a task handler.')
    expect(startButton().disabled).toBe(true)
  })
})

describe('NewReplayPage from Replay again', () => {
  const again = `/new?again=${sampleAgainId}`

  it('keeps the task handler and the time range of the replay, and asks for the new image', async () => {
    stubApp()
    renderPage(again)
    await imageRows()

    expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('Replay again')
    expect(
      screen.getByText(
        (_, element) =>
          element?.tagName === 'SPAN' &&
          element.textContent ===
            'Again from 20261202-091500-3fa2. Task handler and time range are kept. Pick the new image.',
      ),
    ).toBeTruthy()
    expect(part('TaskHandlerPicker').textContent).toBe(
      '2Task handlerorder-pricingKept from the replay. The new image must have it.',
    )
    expect((screen.getByLabelText('Start date') as HTMLInputElement).value).toBe('2026-12-01')
    expect((screen.getByLabelText('Start hour') as HTMLSelectElement).value).toBe('00')
    expect((screen.getByLabelText('End date') as HTMLInputElement).value).toBe('2026-12-02')
    expect((screen.getByLabelText('End hour') as HTMLSelectElement).value).toBe('00')
    expect(summary()).toEqual({
      Image: ['Not picked'],
      'Task handler': ['order-pricing'],
      'Time range (UTC)': ['1 Dec 2026, 00:00', 'to 2 Dec 2026, 00:00 · 24 hours'],
    })
    expect(hint()).toBe('Pick an image.')
    expect(startButton().disabled).toBe(true)
  })

  it('is ready once the new image is picked, and starts with what was kept', async () => {
    const fetched = stubApp({ '/api/replays': () => started })
    renderPage(again)
    await pickImage('main-a83d0e2')

    const group = await screen.findByRole('radiogroup', { name: 'Task handler' })
    expect((within(group).getByRole('radio', { name: 'order-pricing' }) as HTMLInputElement).checked).toBe(true)
    expect(screen.queryByText('Kept from the replay. The new image must have it.')).toBeNull()
    expect(hint()).toBe('Ready to start.')

    fireEvent.click(startButton())

    await screen.findByText('Now at /replays/20261210-101500-4a7e')
    const post = fetched.mock.calls.find(([, init]) => init?.method === 'POST')
    expect(JSON.parse(String(post?.[1]?.body))).toEqual({
      image: 'backend/task-service:main-a83d0e2',
      handler: 'order-pricing',
      from: '2026-12-01T00:00',
      to: '2026-12-02T00:00',
    })
  })

  it('asks for another task handler when the new image does not have the kept one', async () => {
    const status = sampleStatus(sampleAgainId)
    stubApp({ [`/api/replays/${sampleAgainId}`]: { ...status, replay: { ...status.replay, handler: 'stock-sync' } } })
    renderPage(again)
    await pickImage('main-a83d0e2')

    expect(await screen.findByText('stock-sync is not in this image. Pick one of these.')).toBeTruthy()
    expect(summary()['Task handler']).toEqual(['Not picked'])
    expect(hint()).toBe('Pick a task handler.')

    await pickHandler('invoice-reminder')
    expect(screen.queryByText(/is not in this image/)).toBeNull()
    expect(summary()['Task handler']).toEqual(['invoice-reminder'])
    expect(hint()).toBe('Ready to start.')
  })

  it('shows a line while the App loads the replay', async () => {
    stubApp()
    renderPage(again)

    expect(screen.getByText('Loading the replay…')).toBeTruthy()
    expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('Replay again')
    await imageRows()
    expect(screen.queryByText('Loading the replay…')).toBeNull()
  })

  it('gives the empty form and the reason when the App does not know the replay', async () => {
    stubApp({ '/api/replays/20260101-000000-0000': { status: 404, message: "There is no replay '20260101-000000-0000'." } })
    renderPage('/new?again=20260101-000000-0000')
    await imageRows()

    expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('New replay')
    expect(screen.getByRole('alert').textContent).toBe("There is no replay '20260101-000000-0000'.")
    expect(summary()).toEqual({ Image: ['Not picked'], 'Task handler': ['Not picked'], 'Time range (UTC)': ['Not set'] })
    expect(screen.queryByText(/^Again from/)).toBeNull()
  })
})

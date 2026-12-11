import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render } from '@testing-library/react'
import type { ReactElement } from 'react'
import { MemoryRouter } from 'react-router'
import { vi } from 'vitest'

// Renders a page or a component the way main.tsx does: with a router and a client for the API calls.
export function renderInApp(element: ReactElement, path = '/') {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } } })
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[path]}>{element}</MemoryRouter>
    </QueryClientProvider>,
  )
}

// What the stand-in for the App answers at one path: JSON, or a failure with a status and the message of the App.
// A function gets the address and the request, and gives one of the two. That is for an answer that depends on
// the question, like the task handlers of the image that is asked for.
type Failure = { status: number; message: string }
type Answer = unknown | Failure | ((url: URL, init: RequestInit | undefined) => unknown | Failure)

// Stands in for the App: each path of the API gets the answer that is given here.
export function stubApi(answers: Record<string, Answer>) {
  const fetched = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(String(input), 'http://app.test')
    if (!Object.hasOwn(answers, url.pathname)) {
      return Response.json({ message: `There is nothing at ${url.pathname}.` }, { status: 404 })
    }
    const given = answers[url.pathname]
    const answer: unknown = typeof given === 'function' ? given(url, init) : given
    if (isFailure(answer)) return Response.json({ message: answer.message }, { status: answer.status })
    return Response.json(answer)
  })
  vi.stubGlobal('fetch', fetched)
  return fetched
}

function isFailure(answer: unknown): answer is Failure {
  return typeof answer === 'object' && answer !== null && 'status' in answer && 'message' in answer
}

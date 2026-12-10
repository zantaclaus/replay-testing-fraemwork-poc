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

// Stands in for the App: each path of the API gets the JSON that is given here.
// A path can also get a failure: a status and the message of the App.
export function stubApi(answers: Record<string, unknown | { status: number; message: string }>) {
  const fetched = vi.fn(async (input: RequestInfo | URL) => {
    const path = new URL(String(input), 'http://app.test').pathname
    if (!Object.hasOwn(answers, path)) {
      return Response.json({ message: `There is nothing at ${path}.` }, { status: 404 })
    }
    const answer = answers[path]
    if (isFailure(answer)) return Response.json({ message: answer.message }, { status: answer.status })
    return Response.json(answer)
  })
  vi.stubGlobal('fetch', fetched)
  return fetched
}

function isFailure(answer: unknown): answer is { status: number; message: string } {
  return typeof answer === 'object' && answer !== null && 'status' in answer && 'message' in answer
}

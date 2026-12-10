import { cleanup } from '@testing-library/react'
import { afterEach } from 'vitest'

// Every spec starts with an empty page.
afterEach(() => {
  cleanup()
})

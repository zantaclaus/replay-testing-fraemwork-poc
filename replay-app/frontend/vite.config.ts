import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'

export default defineConfig({
  plugins: [react()],
  // While the pages run with `npm run dev`, the API calls go on to the App on port 8080.
  server: {
    proxy: {
      '/api': 'http://127.0.0.1:8080',
      '/docs': 'http://127.0.0.1:8080',
    },
  },
  build: {
    // No font file is put into the stylesheet. A browser then loads only the font files that a page uses.
    assetsInlineLimit: 0,
  },
  // `npm test` runs the specs of the pages in a browser stand-in. It needs no running App.
  test: {
    environment: 'jsdom',
    include: ['src/**/*.test.{ts,tsx}'],
    setupFiles: ['src/test/setup.ts'],
    // A page shows some times in the time zone of its reader. The reader of the specs is in UTC.
    env: { TZ: 'UTC' },
    restoreMocks: true,
    unstubGlobals: true,
  },
})

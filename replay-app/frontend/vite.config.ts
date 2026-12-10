import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// While the pages run with `npm run dev`, the API calls go on to the App on port 8080.
export default defineConfig({
  plugins: [react()],
  server: {
    proxy: {
      '/api': 'http://127.0.0.1:8080',
      '/docs': 'http://127.0.0.1:8080',
    },
  },
})

import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    // In dev, forward /api/* to the Spring Boot backend so we never hardcode localhost
    proxy: {
      '/api': 'http://localhost:8080',
    },
  },
})

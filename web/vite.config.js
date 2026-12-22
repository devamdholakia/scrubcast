import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// In development the agent runs on 8082, in Docker nginx does the same forwarding
const agent = process.env.AGENT_URL ?? 'http://localhost:8082'

export default defineConfig({
  plugins: [react()],
  server: { proxy: { '/api': agent, '/chat': agent } },
})

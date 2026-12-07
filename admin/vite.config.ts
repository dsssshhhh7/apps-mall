import { defineConfig } from 'vite'
export default defineConfig({
  base: '/admin/',
  server: { port: 18327, proxy: { '/api': 'http://127.0.0.1:18326', '/media': 'http://127.0.0.1:18326' } },
})

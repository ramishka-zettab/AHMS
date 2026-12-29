import vue from '@vitejs/plugin-vue'
import { loadEnv } from 'vite'
import { defineConfig } from 'vitest/config'

// The API address comes from the root .env (API_BASE_URL). Only API_* variables are read,
// so no secret in that file can reach the browser bundle.
export default defineConfig(({ mode, command }) => {
  const env = loadEnv(mode, '..', ['API_'])
  // The dev server passes /api on, so the browser sees one address and does not block the calls (no CORS).
  const devProxy = command === 'serve' && !!env.API_BASE_URL
  return {
    plugins: [vue()],
    define: {
      __API_BASE_URL__: JSON.stringify(devProxy ? '' : (env.API_BASE_URL ?? '')),
      // The dev server, the tests and the kill test's build only: no deployable build of any mode has it.
      __OFFLINE_SAMPLE__: JSON.stringify(command === 'serve' || mode === 'offline-test'),
    },
    server: { proxy: devProxy ? { '/api': env.API_BASE_URL! } : undefined },
    test: {
      environment: 'jsdom',
      include: ['src/**/*.test.ts'],
      setupFiles: ['src/test/setup.ts'],
      css: false,
      server: { deps: { inline: ['vuetify'] } },
    },
  }
})

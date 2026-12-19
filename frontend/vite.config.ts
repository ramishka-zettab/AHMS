import vue from '@vitejs/plugin-vue'
import { loadEnv } from 'vite'
import { defineConfig } from 'vitest/config'

// The API address comes from the root .env (API_BASE_URL). Only API_* variables are read,
// so no secret in that file can reach the browser bundle.
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, '..', ['API_'])
  return {
    plugins: [vue()],
    define: {
      __API_BASE_URL__: JSON.stringify(env.API_BASE_URL ?? ''),
    },
    test: {
      environment: 'jsdom',
      include: ['src/**/*.test.ts'],
      setupFiles: ['src/test/setup.ts'],
      css: false,
      server: { deps: { inline: ['vuetify'] } },
    },
  }
})

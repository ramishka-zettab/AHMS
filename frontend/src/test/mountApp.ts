import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory } from 'vue-router'
import App from '../app/App.vue'
import { createAppRouter } from '../app/router'
import { createAppVuetify } from '../app/vuetify'
import { useAuthStore } from '../core/auth/authStore'
import type { SessionUser } from '../core/auth/session'
import { createAppI18n } from '../core/i18n'

export const testUser = (overrides: Partial<SessionUser> = {}): SessionUser => ({
  id: 'u1',
  username: 'test.user',
  displayName: 'Test User',
  roles: [{ code: 'DOCTOR', name: 'Doctor' }],
  permissions: [],
  ...overrides,
})

/** Mounts the whole app at `path`, signed in as `user` (or signed out when null). `beforeMount` runs after the sign-in. */
export async function mountApp(
  path = '/',
  user: SessionUser | null = testUser(),
  beforeMount?: () => void,
) {
  const pinia = createPinia()
  const router = createAppRouter(createMemoryHistory())
  const auth = useAuthStore(pinia)
  if (user) auth.apply({ accessToken: 'test-access', refreshToken: 'test-refresh', user })
  await router.push(path)
  await router.isReady()
  beforeMount?.()
  const wrapper = mount(App, {
    global: { plugins: [pinia, createAppVuetify(), createAppI18n('en'), router] },
    attachTo: document.body,
  })
  await flushPromises()
  return { wrapper, router, auth }
}

/** The labels in the side menu, in order. */
export const menuLabels = (root: ParentNode = document.body) =>
  [...root.querySelectorAll('.v-navigation-drawer .v-list-item-title')].map((el) => el.textContent)

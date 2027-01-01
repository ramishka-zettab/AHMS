import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'
import { useAuthStore } from '../../core/auth/authStore'
import { createAppI18n, messages } from '../../core/i18n'
import type { MyQueueApi } from '../../modules/queue/myQueueApi'
import { testUser } from '../../test/mountApp'
import { createAppVuetify } from '../vuetify'
import HomePage from './HomePage.vue'

const day = { doctorId: 5, total: 7, waiting: 2, seen: 3 }

async function show(
  counts: ReturnType<typeof vi.fn>,
  permissions: string[],
  limitedPermissions: string[] = [],
) {
  const pinia = createPinia()
  useAuthStore(pinia).apply({
    accessToken: 'a',
    refreshToken: 'r',
    user: testUser({ permissions, limitedPermissions }),
  })
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { render: () => null } },
      { path: '/my-queue', name: 'my-queue', component: { render: () => null } },
    ],
  })
  const wrapper = mount(HomePage, {
    props: {
      myQueueApi: { counts } as unknown as MyQueueApi,
      store1Api: { dashboard: vi.fn().mockRejectedValue(new Error('not asked here')) } as never,
    },
    global: { plugins: [pinia, createAppVuetify(), createAppI18n('en'), router] },
  })
  await flushPromises()
  return wrapper
}

enableAutoUnmount(afterEach)

const DOCTOR = ['queue.serve', 'patient.view']

describe('home figures for a doctor', () => {
  it('shows the OPD of today with the seen count, and who is waiting', async () => {
    const wrapper = await show(vi.fn().mockResolvedValue(day), DOCTOR)

    const opd = wrapper.get('[data-test="my-opd"]').text()
    expect(opd).toContain(messages.en.home.myOpd)
    expect(opd).toContain('7')
    expect(opd).toContain('Seen: 3')
    const waiting = wrapper.get('[data-test="waiting-for-me"]').text()
    expect(waiting).toContain(messages.en.home.waitingForMe)
    expect(waiting).toContain('2')
  })

  it('asks for nothing without queue.serve', async () => {
    const counts = vi.fn()
    const wrapper = await show(counts, ['patient.view'])

    expect(counts).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="my-opd"]').exists()).toBe(false)
  })

  it('shows no figures to a user with no doctor profile or when they cannot be read', async () => {
    for (const counts of [
      vi.fn().mockResolvedValue({ ...day, doctorId: null }),
      vi.fn().mockRejectedValue(new Error('offline')),
    ]) {
      const wrapper = await show(counts, DOCTOR)
      expect(wrapper.find('[data-test="my-opd"]').exists()).toBe(false)
    }
  })
})

describe('home for the Head Office store keeper', () => {
  it('shows the store dashboard for a full store1.view grant only', async () => {
    const keeper = await show(vi.fn(), ['store1.view'])
    expect(keeper.find('[data-test="store1-dashboard"]').exists()).toBe(true)

    const admin = await show(vi.fn(), ['store1.view'], ['store1.view'])
    expect(admin.find('[data-test="store1-dashboard"]').exists()).toBe(false)
  })
})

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

const day = {
  doctorId: 5,
  room: '2',
  current: {},
  waiting: [{}, {}],
  toArrive: [{}],
  seen: [{}, {}, {}],
}

async function show(mine: ReturnType<typeof vi.fn>, permissions: string[]) {
  const pinia = createPinia()
  useAuthStore(pinia).apply({
    accessToken: 'a',
    refreshToken: 'r',
    user: testUser({ permissions }),
  })
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { render: () => null } },
      { path: '/my-queue', name: 'my-queue', component: { render: () => null } },
    ],
  })
  const wrapper = mount(HomePage, {
    props: { myQueueApi: { mine } as unknown as MyQueueApi },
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
    const mine = vi.fn()
    const wrapper = await show(mine, ['patient.view'])

    expect(mine).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="my-opd"]').exists()).toBe(false)
  })

  it('shows no figures to a user with no doctor profile or when they cannot be read', async () => {
    for (const mine of [
      vi.fn().mockResolvedValue({ ...day, doctorId: null }),
      vi.fn().mockRejectedValue(new Error('offline')),
    ]) {
      const wrapper = await show(mine, DOCTOR)
      expect(wrapper.find('[data-test="my-opd"]').exists()).toBe(false)
    }
  })
})

import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { testUser } from '../../test/mountApp'
import type { ReferenceDataApi } from '../reference-data/api'
import type { MyQueueApi } from './myQueueApi'
import MyQueuePage from './MyQueuePage.vue'
import type { MyQueue, MyQueueEntry } from './types'

const t = messages.en.myQueue
const p = messages.en.patients

const entry = (id: number, over: Partial<MyQueueEntry> = {}): MyQueueEntry => ({
  tokenId: id,
  appointmentId: null,
  tokenNo: `W-00${id}`,
  patientId: id,
  pid: `PID-T${id}`,
  patientName: `Sample ${id}`,
  sexCode: 'F',
  age: 40 + id,
  time: '2027-01-04T03:30:00Z',
  visitType: 'PAYING',
  allergyStatus: 'NOT_RECORDED',
  allergies: [],
  ...over,
})

const queue = (over: Partial<MyQueue> = {}): MyQueue => ({
  doctorId: 5,
  room: '2',
  current: entry(1, {
    allergyStatus: 'RECORDED',
    allergies: [
      { substance: 'Yashtimadhu', allergyTypeCode: null, severityCode: null, reaction: 'rash' },
    ],
  }),
  waiting: [entry(2, { allergyStatus: 'NONE_KNOWN', visitType: 'NON_PAYING' })],
  toArrive: [entry(3, { tokenId: null, tokenNo: null, appointmentId: 9 })],
  seen: [entry(4)],
  ...over,
})

const fakeApi = (over: Partial<Record<keyof MyQueueApi, unknown>> = {}) =>
  ({
    mine: vi.fn().mockResolvedValue(queue()),
    callNext: vi.fn().mockResolvedValue(queue({ current: entry(2) })),
    ...over,
  }) as unknown as MyQueueApi & Record<string, ReturnType<typeof vi.fn>>

const referenceApi = {
  getList: vi.fn().mockResolvedValue({
    key: 'gender',
    name: 'gender',
    items: [{ code: 'F', active: true, sortOrder: 1, labels: { en: 'Female' } }],
  }),
} as unknown as ReferenceDataApi

async function show(api: MyQueueApi, permissions = ['queue.serve', 'consultation.view']) {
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
      { path: '/patients/:id/history', name: 'patient-history', component: { render: () => null } },
    ],
  })
  const wrapper = mount(MyQueuePage, {
    props: { api, referenceApi },
    global: { plugins: [pinia, createAppVuetify(), createAppI18n('en'), router] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

enableAutoUnmount(afterEach)

describe('my OPD queue', () => {
  beforeEach(() => {
    document.body.innerHTML = ''
  })

  it('shows the four lists with the patient details and allergy state', async () => {
    const wrapper = await show(fakeApi())

    const current = wrapper.get('[data-test="current"]').text()
    expect(current).toContain('W-001')
    expect(current).toContain('Sample 1')
    expect(current).toContain('PID-T1')
    expect(current).toContain('41')
    expect(current).toContain('Female')
    expect(current).toContain(messages.en.queue.visitType.PAYING)
    expect(current).toContain('Yashtimadhu: rash')
    const waiting = wrapper.get('[data-test="waiting"]').text()
    expect(waiting).toContain(p.allergyNone)
    expect(waiting).toContain(messages.en.queue.visitType.NON_PAYING)
    expect(wrapper.get('[data-test="toArrive"]').text()).toContain(p.allergyNotRecorded)
    expect(wrapper.get('[data-test="seen"]').text()).toContain('Sample 4')
  })

  it('calls the next patient with the token on screen, once per click', async () => {
    const api = fakeApi()
    const wrapper = await show(api)

    await wrapper.get('[data-test="call-next"]').trigger('click', { detail: 1 })
    await wrapper.get('[data-test="call-next"]').trigger('click', { detail: 2 })
    await flushPromises()

    expect(api.callNext).toHaveBeenCalledTimes(1)
    expect(api.callNext).toHaveBeenCalledWith(1)
  })

  it('says when the queue had already moved and reads it again', async () => {
    const api = fakeApi({
      callNext: vi.fn().mockRejectedValue(new ApiRequestError(409, UNKNOWN_ERROR)),
    })
    const wrapper = await show(api)

    await wrapper.get('[data-test="call-next"]').trigger('click', { detail: 1 })
    await flushPromises()

    expect(wrapper.get('[data-test="error"]').text()).toContain(messages.en.queue.conflict)
    expect(api.mine).toHaveBeenCalledTimes(2)
  })

  it('tells a user without a doctor profile, with nothing to press', async () => {
    const wrapper = await show(
      fakeApi({
        mine: vi
          .fn()
          .mockResolvedValue(
            queue({ doctorId: null, current: null, waiting: [], toArrive: [], seen: [] }),
          ),
      }),
    )

    expect(wrapper.get('[data-test="no-profile"]').text()).toContain(t.noProfile)
    expect(wrapper.find('[data-test="call-next"]').exists()).toBe(false)
  })

  it('cannot call when nobody is there', async () => {
    const wrapper = await show(
      fakeApi({ mine: vi.fn().mockResolvedValue(queue({ current: null, waiting: [] })) }),
    )

    expect(wrapper.get('[data-test="call-next"]').attributes('disabled')).toBeDefined()
  })

  it('links a row to the history only for a user who may read it', async () => {
    const wrapper = await show(fakeApi())
    expect(wrapper.get('[data-test="history-1"]').attributes('href')).toBe('/patients/1/history')
    wrapper.unmount()

    const without = await show(fakeApi(), ['queue.serve'])
    expect(without.find('[data-test="history-1"]').exists()).toBe(false)
  })
})

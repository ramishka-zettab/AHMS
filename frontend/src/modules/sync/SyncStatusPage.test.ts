import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { saveDevice, saveUploadPolicy } from '../../core/offline/device'
import { addEntry, noteEntry, settleEntry } from '../../core/offline/outbox'
import { uploadState } from '../../core/offline/uploader'
import { closeVault, openVault } from '../../core/offline/vault'
import { resetOfflineStore } from '../../test/offline'
import { mountApp, testUser } from '../../test/mountApp'
import SyncStatusPage from './SyncStatusPage.vue'
import type { SyncDevice, SyncStatusApi } from './syncStatusApi'

vi.mock('../../core/auth/authApi')

const t = messages.en.syncStatus
const ADMIN = ['sync.status.view', 'settings.edit', 'conflict.resolve']

const device = (overrides: Partial<SyncDevice> = {}): SyncDevice => ({
  id: 1,
  shortName: 'REC1',
  department: 'Reception',
  wardMain: false,
  status: 'ACTIVE',
  lastUploadAt: '2027-01-04T03:30:00Z',
  warning: 'NONE',
  ...overrides,
})

function fakeApi(overrides: Partial<SyncStatusApi> = {}) {
  return {
    devices: vi
      .fn()
      .mockResolvedValue([
        device(),
        device({ id: 2, shortName: 'PH1', warning: 'WARNING', wardMain: true }),
        device({ id: 3, shortName: 'WD1', warning: 'ALERT', lastUploadAt: null }),
        device({ id: 4, shortName: 'OLD1', status: 'REVOKED' }),
      ]),
    openClashes: vi.fn().mockResolvedValue(3),
    ...overrides,
  } as SyncStatusApi & Record<'devices' | 'openClashes', ReturnType<typeof vi.fn>>
}

function setOnline(value: boolean) {
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(value)
  window.dispatchEvent(new Event(value ? 'online' : 'offline'))
  return flushPromises()
}

async function mountPage(api: SyncStatusApi, permissions = ADMIN) {
  const pinia = createPinia()
  useAuthStore(pinia).apply({
    accessToken: 'a',
    refreshToken: 'r',
    user: testUser({ permissions }),
  })
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div />' } },
      { path: '/sync/clashes', name: 'clashes', component: { template: '<div />' } },
    ],
  })
  const wrapper = mount(SyncStatusPage, {
    props: { api },
    global: { plugins: [pinia, router, createAppVuetify(), createAppI18n('en')] },
  })
  await flushPromises()
  return wrapper
}

const setUp = () => saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
const register = () => addEntry({ entity: 'patient', type: 'patient.register', payload: {} })

describe('sync status page', () => {
  beforeEach(async () => {
    closeVault()
    await resetOfflineStore()
    Object.assign(uploadState, { status: 'idle', waitingFor: null })
  })
  afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
  })

  it('says so on a computer that is not set up for offline work', async () => {
    const wrapper = await mountPage(fakeApi())
    await vi.waitFor(() => expect(wrapper.get('[data-test="queue"]').text()).toContain(t.notSetUp))
  })

  it('lists what waits or was refused, naming only the signed-in user’s own changes', async () => {
    await setUp()
    await openVault({ id: 'u2', username: 'b.silva' }, 'pw')
    await register()
    await openVault(testUser(), 'pw')
    await register()
    await register()
    await register()
    await settleEntry(3, { status: 'REJECTED', code: 'VALIDATION_FAILED' })
    await settleEntry(4, { status: 'UPLOADED' })

    const wrapper = await mountPage(fakeApi())
    const row = (seq: number) => wrapper.get(`[data-test="change-${seq}"]`).text()
    await vi.waitFor(() => expect(row(2)).toContain(t.changeType.patient_register))
    expect(row(1)).toContain(t.otherUser)
    expect(row(1)).not.toContain(t.changeType.patient_register)
    expect(row(2)).toContain(t.changeState.PENDING)
    expect(row(3)).toContain('VALIDATION_FAILED')
    expect(wrapper.find('[data-test="change-4"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="queue"]').text()).toContain(
      t.waitingCount.replace('{count}', '2'),
    )
  })

  it('says in words that an administrator refused a held entry', async () => {
    await setUp()
    await openVault(testUser(), 'pw')
    await register()
    await settleEntry(1, { status: 'REJECTED', code: 'REFUSED_BY_REVIEW' })

    const wrapper = await mountPage(fakeApi())

    await vi.waitFor(() =>
      expect(wrapper.get('[data-test="change-1"]').text()).toContain(
        t.changeState.REFUSED_BY_REVIEW,
      ),
    )
    expect(wrapper.get('[data-test="change-1"]').text()).not.toContain('REFUSED_BY_REVIEW')
  })

  it('says that a waiting entry has been sent for approval', async () => {
    await setUp()
    await openVault(testUser(), 'pw')
    await register()
    await register()
    await noteEntry(1, { held: true })

    const wrapper = await mountPage(fakeApi())

    const row = (seq: number) => wrapper.get(`[data-test="change-${seq}"]`).text()
    await vi.waitFor(() => expect(row(1)).toContain(t.changeState.HELD))
    expect(row(2)).toContain(t.changeState.PENDING)
  })

  it('shows the last upload, who the queue waits for and that it is overdue', async () => {
    const saved = new Date('2026-03-01T08:00:00Z')
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(saved)
    await setUp()
    await openVault(testUser(), 'pw')
    await saveUploadPolicy({ warnAfterHours: 4 })
    await register()
    vi.setSystemTime(saved.getTime() + 4 * 3_600_000)

    const wrapper = await mountPage(fakeApi())
    const queue = () => wrapper.get('[data-test="queue"]').text()
    await vi.waitFor(() => expect(queue()).toContain(t.overdue))
    expect(wrapper.get('[data-test="last-upload"]').text()).toContain(t.never)

    Object.assign(uploadState, { status: 'waiting', waitingFor: 'b.silva' })
    await flushPromises()
    expect(queue()).toContain(t.waitingFor.replace('{user}', 'b.silva'))
    uploadState.status = 'attention'
    await flushPromises()
    expect(queue()).toContain(t.needsAttention)
  })

  it('lists the computers with their upload warning in words', async () => {
    const wrapper = await mountPage(fakeApi())
    const row = (name: string) => wrapper.get(`[data-test="device-${name}"]`).text()
    expect(row('REC1')).toContain('Reception')
    expect(row('REC1')).toContain(t.warning.NONE)
    expect(row('REC1')).toContain('2027')
    expect(row('PH1')).toContain(t.warning.WARNING)
    expect(row('PH1')).toContain(t.wardMain)
    expect(row('WD1')).toContain(t.warning.ALERT)
    expect(row('WD1')).toContain(t.never)
    expect(row('OLD1')).toContain(t.deviceStatus.REVOKED)
  })

  it('shows the number of open clashes with a link to them', async () => {
    const wrapper = await mountPage(fakeApi())
    expect(wrapper.get('[data-test="clash-count"]').text()).toBe('3')
    expect(wrapper.get('[data-test="clashes"] a').attributes('href')).toBe('/sync/clashes')
  })

  it('asks only for what the user may see', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api, ['sync.status.view'])
    expect(api.devices).not.toHaveBeenCalled()
    expect(api.openClashes).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="devices"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="clashes"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="connection"]').text()).toContain(messages.en.shell.online)
  })

  it('shows one failure without hiding the other part', async () => {
    const api = fakeApi({
      devices: vi.fn().mockRejectedValue(new ApiRequestError(403, UNKNOWN_ERROR)),
    })
    const wrapper = await mountPage(api)
    expect(wrapper.get('[data-test="error"]').text()).toContain(messages.en.error.http['403'])
    expect(wrapper.get('[data-test="clash-count"]').text()).toBe('3')
  })

  it('asks nothing while offline and loads when the connection is back', async () => {
    await setOnline(false)
    const api = fakeApi()
    const wrapper = await mountPage(api)
    expect(api.devices).not.toHaveBeenCalled()
    expect(wrapper.get('[data-test="offline"]').text()).toContain(t.offline)
    expect(wrapper.get('[data-test="connection"]').text()).toContain(messages.en.shell.offline)

    await setOnline(true)
    expect(api.devices).toHaveBeenCalledOnce()
    expect(wrapper.find('[data-test="offline"]').exists()).toBe(false)
  })

  it('is the screen at /sync', async () => {
    const { wrapper } = await mountApp('/sync', testUser({ permissions: ['sync.status.view'] }))
    expect(wrapper.findComponent(SyncStatusPage).exists()).toBe(true)
  })
})

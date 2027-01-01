import { DOMWrapper, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, NETWORK_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { saveDevice } from '../../core/offline/device'
import { applyPulled } from '../../core/offline/localStore'
import { refreshLocalStatus } from '../../core/offline/localStatus'
import { listEntries, readEntry, settleEntry } from '../../core/offline/outbox'
import { closeVault, openVault } from '../../core/offline/vault'
import { testUser } from '../../test/mountApp'
import { resetOfflineStore } from '../../test/offline'
import { plusDays } from './schedule'
import { hospitalToday } from '../price-list/priceFields'
import MySessionsPage from './MySessionsPage.vue'

vi.mock('../../core/offline/uploadService', () => ({ kickUpload: vi.fn() }))

const en = messages.en
const session = (id: number, extra: object = {}) => ({
  id,
  pid: `TEST-${id}`,
  patientName: `Patient ${id}`,
  sexCode: 'FEMALE',
  age: 40,
  allergyStatus: 'NONE_KNOWN',
  allergies: [],
  therapyNameEn: 'Test therapy',
  therapyNameSi: null,
  therapyNameTa: null,
  roomName: 'Room A',
  time: '08:00:00',
  endsAt: '09:00:00',
  status: 'SCHEDULED',
  reasonCode: null,
  sessionsLeft: null,
  usesHeat: false,
  ruleMissed: null,
  ...extra,
})
const list = (key: string, code: string) => ({
  key,
  name: key,
  items: [{ code, labels: { en: code, si: null, ta: null }, sortOrder: 1, active: true }],
})
/** Invented limits. */
const WINDOW = {
  systolic_min: '100',
  systolic_max: '140',
  diastolic_min: '60',
  diastolic_max: '90',
}

const store = (window: Record<string, string> = WINDOW) =>
  applyPulled({
    reset: false,
    dropBefore: null,
    records: [
      {
        entity: 'snapshot',
        id: 'therapySessions',
        value: [
          { date: hospitalToday(), sessions: [session(1), session(2, { usesHeat: true })] },
          { date: plusDays(hospitalToday(), 1), sessions: [session(3)] },
        ],
      },
      {
        entity: 'snapshot',
        id: 'referenceData',
        value: {
          lists: [list('session_pre_check', 'CONSENT'), list('session_skip_reason', 'OTHER')],
        },
      },
      {
        entity: 'snapshot',
        id: 'settings',
        value: Object.entries(window).map(([name, value]) => ({
          key: `ward.heat_bp_${name}`,
          value,
        })),
      },
    ],
  })

const noAnswer = () => new ApiRequestError(0, NETWORK_ERROR)
const api = { mine: vi.fn(), start: vi.fn(), end: vi.fn() }
const body = () => new DOMWrapper(document.body)
const find = (test: string) => body().find(`[data-test="${test}"]`)

/** The local database answers on later turns of the event loop. */
async function settle() {
  for (let i = 0; i < 6; i++) {
    await new Promise((resolve) => setTimeout(resolve, 10))
    await flushPromises()
  }
}
async function open(getList = vi.fn().mockRejectedValue(noAnswer())) {
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().apply({
    accessToken: 'test-access',
    refreshToken: 'test-refresh',
    user: testUser({ permissions: ['therapy.session.record'] }),
  })
  const wrapper = mount(MySessionsPage, {
    props: {
      api,
      refApi: { getList },
    } as never,
    global: { plugins: [pinia, createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await settle()
  return wrapper
}
async function click(test: string) {
  await find(test).trigger('click')
  await settle()
}
async function submit() {
  await find('record-form').trigger('submit')
  await settle()
}
async function fillStart(upper: string, lower: string) {
  await body().find('[data-test="check-CONSENT"] input').setValue(true)
  await body().find('[data-test="systolic"] input').setValue(upper)
  await body().find('[data-test="diastolic"] input').setValue(lower)
  await submit()
}
async function connect(online: boolean) {
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(online)
  window.dispatchEvent(new Event(online ? 'online' : 'offline'))
  await settle()
}
const saved = async () =>
  Promise.all(
    (await listEntries()).map(async (row) => {
      const entry = await readEntry(row)
      return [entry.type, JSON.parse(entry.payload!)]
    }),
  )
const rowOf = (wrapper: VueWrapper, index: number) =>
  wrapper.findAll('[data-test="session"]')[index]!.text()

describe('my sessions without a connection', () => {
  beforeEach(async () => {
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'TH1', department: 'Therapy', wardMain: false }, 'c')
    await openVault({ id: testUser().id, username: testUser().username }, 'pw')
    await store()
    for (const call of Object.values(api)) call.mockReset()
    api.mine.mockRejectedValue(noAnswer())
    await connect(false)
  })
  afterEach(() => {
    closeVault()
    vi.restoreAllMocks()
    document.body.innerHTML = ''
  })

  it('records a start and an end here, in order, and shows them at once', async () => {
    const wrapper = await open()
    expect(api.mine).not.toHaveBeenCalled()
    expect(find('offline').text()).toBe(en.mySessions.offlineQueue)
    await click('record-1')
    await fillStart('120', '80')
    expect(find('queued').exists()).toBe(true)
    expect(rowOf(wrapper, 0)).toContain(en.therapySchedule.status.IN_PROGRESS)
    expect(rowOf(wrapper, 0)).toContain(en.mySessions.waiting)
    await click('record-1')
    await submit()
    expect(rowOf(wrapper, 0)).toContain(en.therapySchedule.status.DONE)
    expect(find('record-1').exists()).toBe(false)
    expect(await saved()).toEqual([
      [
        'treatment.session-start',
        { sessionId: 1, systolic: 120, diastolic: 80, preChecks: ['CONSENT'] },
      ],
      [
        'treatment.session-end',
        { sessionId: 1, outcome: 'DONE', reasonCode: null, from: 'SCHEDULED' },
      ],
    ])
    expect(api.start).not.toHaveBeenCalled()
  })

  it('does not count its own unsent start as having seen the session run', async () => {
    const wrapper = await open()
    await click('record-1')
    await fillStart('120', '80')
    await click('record-1')
    await body().find('[data-test="outcome-SKIPPED"] input').setValue()
    wrapper.findAllComponents({ name: 'VSelect' }).at(-1)!.vm.$emit('update:modelValue', 'OTHER')
    await submit()
    expect((await saved())[1]).toEqual([
      'treatment.session-end',
      { sessionId: 1, outcome: 'SKIPPED', reasonCode: 'OTHER', from: 'SCHEDULED' },
    ])
  })

  it('blocks a heat therapy outside the limits kept here', async () => {
    await open()
    await click('record-2')
    await fillStart('141', '80')
    expect(find('systolic').text()).toContain(en.validation.BpOutsideWindow)
    await fillStart('140', '91')
    expect(find('systolic').text()).toContain(en.validation.BpOutsideWindow)
    expect(await listEntries()).toHaveLength(0)
    await fillStart('140', '60')
    expect(await listEntries()).toHaveLength(1)
  })

  it('blocks a heat therapy while a limit is not set', async () => {
    await store({ ...WINDOW, diastolic_max: undefined as never })
    await open()
    await click('record-2')
    await fillStart('120', '80')
    expect(find('systolic').text()).toContain(en.validation.BpWindowNotSet)
    expect(await listEntries()).toHaveLength(0)
  })

  it('shows tomorrow but records nothing for it, and says when a day is not here', async () => {
    const wrapper = await open()
    await click('next')
    expect(rowOf(wrapper, 0)).toContain('Patient 3')
    expect(find('record-3').exists()).toBe(false)
    await click('next')
    expect(find('error').text()).toBe(en.mySessions.notStored)
  })

  it('saves here when the server does not answer, and keeps later steps behind it', async () => {
    await connect(true)
    api.mine.mockResolvedValue([session(1)])
    api.start.mockRejectedValue(noAnswer())
    await open()
    await click('record-1')
    await fillStart('120', '80')
    expect(api.start).toHaveBeenCalledTimes(1)
    expect(await listEntries()).toHaveLength(1)
    await click('record-1')
    await submit()
    expect(api.end).not.toHaveBeenCalled()
    expect(await listEntries()).toHaveLength(2)
  })

  it('ends here a session that was started while connected', async () => {
    await connect(true)
    api.mine.mockResolvedValueOnce([session(1)]).mockRejectedValue(noAnswer())
    api.start.mockResolvedValue(undefined)
    const wrapper = await open()
    await click('record-1')
    await fillStart('120', '80')
    expect(rowOf(wrapper, 0)).toContain(en.therapySchedule.status.IN_PROGRESS)
    await connect(false)
    await click('record-1')
    await submit()
    expect(await saved()).toEqual([
      [
        'treatment.session-end',
        { sessionId: 1, outcome: 'DONE', reasonCode: null, from: 'IN_PROGRESS' },
      ],
    ])
  })

  it('keeps the list it last showed, not an older one', async () => {
    await connect(true)
    api.mine.mockResolvedValue([session(1, { status: 'DONE' })])
    const wrapper = await open()
    await connect(false)
    expect(rowOf(wrapper, 0)).toContain(en.therapySchedule.status.DONE)
  })

  it('starts nothing while the list of checks is still loading', async () => {
    await open(vi.fn().mockReturnValue(new Promise(() => {})))
    await click('record-1')
    await body().find('[data-test="systolic"] input').setValue('120')
    await body().find('[data-test="diastolic"] input').setValue('80')
    expect(find('record-save').attributes('disabled')).toBeDefined()
    await submit()
    expect(find('record-dialog').exists()).toBe(true)
    expect(await listEntries()).toHaveLength(0)
  })

  it('does not save here what the server refused', async () => {
    await connect(true)
    api.mine.mockResolvedValue([session(1)])
    api.start.mockRejectedValue(
      new ApiRequestError(409, { code: 'X', messageKey: 'x', fieldErrors: [], traceId: 't' }),
    )
    await open()
    await click('record-1')
    await fillStart('120', '80')
    expect(find('record-error').text()).toContain(en.mySessions.changed)
    expect(await listEntries()).toHaveLength(0)
  })

  it('drops the waiting mark once the entry was sent', async () => {
    const wrapper = await open()
    await click('record-1')
    await fillStart('120', '80')
    await settleEntry(1, { status: 'UPLOADED' })
    api.mine.mockResolvedValue([session(1, { status: 'IN_PROGRESS' })])
    await connect(true)
    await vi.waitFor(() => expect(find('waiting').exists()).toBe(false))
    expect(rowOf(wrapper, 0)).toContain(en.therapySchedule.status.IN_PROGRESS)
  })

  it('tells the therapist that the server refused a step, until they have seen it', async () => {
    const wrapper = await open()
    await click('record-1')
    await fillStart('120', '80')
    await click('record-1')
    await submit()
    await settleEntry(1, { status: 'UPLOADED' })
    await settleEntry(2, { status: 'REJECTED', code: 'SESSION_CLOSED' })
    await refreshLocalStatus()
    await settle()
    const notice = find('refused').text()
    expect(notice).toContain('Patient 1 (TEST-1)')
    expect(notice).toContain(en.therapySchedule.status.DONE)
    expect(notice).toContain(en.refused.why.SESSION_CLOSED)
    // The list is read again, so the refused step no longer shows as waiting.
    expect(find('waiting').exists()).toBe(false)
    await click('next')
    expect(find('refused').text()).toContain(en.mySessions.unknownSession)
    await click('refused-seen')
    expect(find('refused').exists()).toBe(false)
    expect(wrapper.find('[data-test="session"]').exists()).toBe(true)
  })

  it('cannot record on a computer that is not set up', async () => {
    await resetOfflineStore()
    closeVault()
    await open()
    expect(find('offline').text()).toBe(en.mySessions.offline)
    expect(find('record-1').exists()).toBe(false)
  })
})

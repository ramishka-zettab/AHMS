import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory } from 'vue-router'
import { createAppRouter } from '../../app/router'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { request, transaction } from '../../core/offline/db'
import { saveDevice } from '../../core/offline/device'
import { applyPulled } from '../../core/offline/localStore'
import { addEntry, listEntries, noteEntry, readEntry } from '../../core/offline/outbox'
import { closeVault, openVault } from '../../core/offline/vault'
import { createAppVuetify } from '../../app/vuetify'
import { resetOfflineStore } from '../../test/offline'
import { testUser } from '../../test/mountApp'
import WalkInPage from './WalkInPage.vue'

vi.mock('../../core/offline/uploadService', () => ({ kickUpload: vi.fn() }))

// 00:30 on Wednesday 30 December in the hospital, still Tuesday the 29th in UTC.
const NOW = new Date('2026-12-29T19:00:00Z')
const weekday = 3
const today = '2026-12-30'
const session = { weekday, from: '08:00:00', to: '12:00:00' }
const doctor = (doctorId: number, extra: object = {}) => ({
  doctorId,
  name: `Doctor ${doctorId}`,
  title: null,
  room: '2',
  waiting: 3,
  sessions: [session],
  leave: [],
  ...extra,
})

function setOnline(value: boolean) {
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(value)
  window.dispatchEvent(new Event(value ? 'online' : 'offline'))
}

async function store() {
  await applyPulled({
    reset: false,
    dropBefore: null,
    records: [
      {
        entity: 'patient',
        id: '3',
        value: {
          id: 3,
          pid: 'PID-T3',
          firstName: 'Sample',
          lastName: 'Three',
          mobile: '0700000003',
          patientType: 'NON_PAYING',
          status: 'ACTIVE',
        },
      },
      {
        entity: 'snapshot',
        id: 'registrationRules',
        value: {
          phoneDigits: 10,
          adultAgeYears: 18,
          notice: { version: 6, approved: false, text: { en: 'N', si: 'N', ta: 'N' } },
        },
      },
      {
        entity: 'snapshot',
        id: 'opdDoctors',
        value: {
          date: today,
          doctors: [doctor(5), doctor(6, { leave: [{ from: today, to: today }] })],
        },
      },
    ],
  })
}

const api = {
  doctors: vi.fn().mockRejectedValue(new Error('no connection')),
  walkIn: vi.fn(),
  today: vi.fn(),
}
const patientsApi = { search: vi.fn(), get: vi.fn() }

const quickApi = {
  privacyNotice: vi.fn().mockRejectedValue(new Error('no answer')),
  registerQuick: vi.fn(),
}

async function open() {
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().apply({
    accessToken: 'test-access',
    refreshToken: 'test-refresh',
    user: testUser({ permissions: ['appointment.manage', 'patient.view', 'patient.create'] }),
  })
  const wrapper = mount(WalkInPage, {
    props: { api, patientsApi, referenceApi: { getList: vi.fn() }, quickApi } as never,
    global: {
      plugins: [
        pinia,
        createAppVuetify(),
        createAppI18n('en'),
        createAppRouter(createMemoryHistory()),
      ],
    },
    attachTo: document.body,
  })
  await settle()
  return wrapper
}

/** The local database answers on later turns of the event loop. */
async function settle() {
  for (let i = 0; i < 5; i++) {
    await new Promise((resolve) => setTimeout(resolve, 10))
    await flushPromises()
  }
}

type Page = Awaited<ReturnType<typeof open>>

async function find(wrapper: Page, q: string) {
  await wrapper.find('[data-test="query"] input').setValue(q)
  await wrapper.find('[data-test="search-form"]').trigger('submit')
  await settle()
}

async function issue(wrapper: Page, patient: string) {
  await wrapper.find(`[data-test="patient-${patient}"]`).trigger('click')
  await wrapper.find('[data-test="doctor-5"] input').setValue(true)
  await flushPromises()
  await wrapper.find('[data-test="visit-form"]').trigger('submit')
  await settle()
}

const queued = async () =>
  Promise.all(
    (await listEntries()).map(async (row) => {
      const entry = await readEntry(row)
      return { type: entry.type, payload: JSON.parse(entry.payload!) }
    }),
  )

describe('walk-in without a connection', () => {
  beforeEach(async () => {
    closeVault()
    await resetOfflineStore()
    // Only the clock is faked: the local database runs on the real timers.
    vi.useFakeTimers({ toFake: ['Date'], now: NOW })
    await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
    await openVault({ id: testUser().id, username: testUser().username }, 'pw')
    await store()
    setOnline(false)
  })
  afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
    api.walkIn.mockReset()
    api.doctors.mockReset().mockRejectedValue(new Error('no connection'))
    patientsApi.search.mockReset()
    quickApi.registerQuick.mockReset()
    document.body.innerHTML = ''
  })

  it('finds a stored patient, shows who is on duty and saves the walk-in with its own token', async () => {
    const wrapper = await open()
    expect(wrapper.find('[data-test="doctor-6"] input').attributes('disabled')).toBeDefined()

    await find(wrapper, 'three')
    await issue(wrapper, '3')

    expect(wrapper.find('[data-test="done"]').text()).toContain('W-REC1-001')
    expect(await queued()).toEqual([
      {
        type: 'opd.walk-in',
        payload: {
          pid: 'PID-T3',
          doctorId: 5,
          visitType: 'NON_PAYING',
          reason: null,
          complaint: null,
          tokenNo: 'W-REC1-001',
        },
      },
    ])
    expect(api.walkIn).not.toHaveBeenCalled()
    expect(patientsApi.search).not.toHaveBeenCalled()
  })

  it('takes a patient registered offline by their temporary number', async () => {
    await addEntry({
      entity: 'patient',
      type: 'patient.register',
      payload: {
        tempNumber: 'TMP-REC1-0001',
        registration: {
          firstName: 'New',
          lastName: 'Person',
          nic: '900000000V',
          patientType: 'PAYING',
        },
      },
    })
    const wrapper = await open()

    await find(wrapper, '900000000v')
    await issue(wrapper, 'TMP-REC1-0001')

    expect((await queued())[1]!.payload).toMatchObject({
      pid: 'TMP-REC1-0001',
      tokenNo: 'W-REC1-001',
    })
  })

  it('searches without the entries handed over for approval, which it cannot read', async () => {
    const entry = await addEntry({
      entity: 'patient',
      type: 'patient.register',
      payload: { tempNumber: 'TMP-REC1-0001', registration: { firstName: 'Gone' } },
    })
    await noteEntry(entry.seq, { handOver: true })
    await transaction(['outbox'], 'readwrite', async (tx) => {
      const store = tx.objectStore('outbox')
      const row = await request(store.get(entry.seq))
      store.put({ ...row, body: { ...row.body, iv: new Uint8Array(12) } })
    })
    const wrapper = await open()

    await find(wrapper, 'three')
    await issue(wrapper, '3')

    expect(wrapper.find('[data-test="done"]').text()).toContain('W-REC1-001')
  })

  it('does not give a second token to a patient whose walk-in is still waiting', async () => {
    const wrapper = await open()
    await find(wrapper, 'three')
    await issue(wrapper, '3')
    await wrapper.find('[data-test="next"]').trigger('click')
    await settle()

    await find(wrapper, 'three')
    await issue(wrapper, '3')

    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
    expect(await queued()).toHaveLength(1)
  })

  async function quickRegister(wrapper: Page, typed: Record<string, string>, signedBy: string) {
    await wrapper.find('[data-test="quick"]').trigger('click')
    await settle()
    for (const [field, value] of Object.entries(typed)) {
      await wrapper.find(`[data-test="${field}"] input`).setValue(value)
    }
    const select = (label: string) =>
      wrapper.findAllComponents({ name: 'VSelect' }).find((s) => s.props('label') === label)!
    const labels = messages.en.registration.field
    select(labels.sexCode).vm.$emit('update:modelValue', 'FEMALE')
    select(labels.language).vm.$emit('update:modelValue', 'EN')
    select(labels.patientType).vm.$emit('update:modelValue', 'PAYING')
    select(labels.signedBy).vm.$emit('update:modelValue', signedBy)
    await wrapper.find('[data-test="signed"] input').setValue(true)
    await wrapper.find('[data-test="quick-form"]').trigger('submit')
    await settle()
  }

  const person = { firstName: 'New', lastName: 'Walker', age: '30', mobile: '0700000009' }

  it('quick-registers with a temporary number and then gives the token', async () => {
    const wrapper = await open()

    await quickRegister(wrapper, person, 'PATIENT')
    expect(wrapper.find('[data-test="chosen"]').text()).toContain('TMP-REC1-0001')
    await wrapper.find('[data-test="doctor-5"] input').setValue(true)
    await flushPromises()
    await wrapper.find('[data-test="visit-form"]').trigger('submit')
    await settle()

    const [registration, walkIn] = await queued()
    expect(registration).toMatchObject({
      type: 'patient.register',
      payload: {
        tempNumber: 'TMP-REC1-0001',
        quick: true,
        registration: {
          firstName: 'New',
          ageYears: 30,
          mobile: '0700000009',
          privacyNotice: {
            signed: true,
            signedBy: 'PATIENT',
            guardianName: null,
            guardianRelationshipCode: null,
            noticeVersion: 6,
            photoConsent: false,
            researchConsent: false,
          },
        },
      },
    })
    expect(walkIn).toMatchObject({ type: 'opd.walk-in', payload: { pid: 'TMP-REC1-0001' } })
  })

  it('does not save a guardian who has not said how they are related', async () => {
    const wrapper = await open()

    await quickRegister(wrapper, person, 'GUARDIAN')

    expect(wrapper.text()).toContain(messages.en.validation.NotNull)
    expect(await queued()).toHaveLength(0)
  })

  it('does not save a registration the server would refuse', async () => {
    const wrapper = await open()

    await quickRegister(wrapper, { ...person, age: '9', mobile: '07000' }, 'PATIENT')

    const form = wrapper.find('[data-test="quick-form"]').text()
    expect(form).toContain(messages.en.validation.PhoneDigits)
    expect(form).toContain(messages.en.validation.GuardianRequired)
    expect(await queued()).toHaveLength(0)
  })

  it('queues a quick registration the server does not answer', async () => {
    setOnline(true)
    quickApi.registerQuick.mockRejectedValue(new ApiRequestError(503, { code: 'X' } as never))
    const wrapper = await open()

    await quickRegister(wrapper, person, 'PATIENT')

    expect((await queued()).map((e) => e.type)).toEqual(['patient.register'])
  })

  it('shows a server error on quick registration instead of queueing', async () => {
    setOnline(true)
    quickApi.registerQuick.mockRejectedValue(
      new ApiRequestError(500, { code: 'X', fieldErrors: [] } as never),
    )
    const wrapper = await open()

    await quickRegister(wrapper, person, 'PATIENT')

    expect(wrapper.find('[data-test="quick-error"]').exists()).toBe(true)
    expect(await queued()).toHaveLength(0)
  })

  it('does not queue under another user who signed in while the save was waiting', async () => {
    setOnline(true)
    let fail!: (error: unknown) => void
    quickApi.registerQuick.mockReturnValue(new Promise((_, reject) => (fail = reject)))
    const wrapper = await open()
    await quickRegister(wrapper, person, 'PATIENT')

    const next = testUser({ id: 'u-next', username: 'next.user' })
    closeVault()
    await openVault({ id: next.id, username: next.username }, 'pw')
    useAuthStore().user = next
    await settle()
    fail(new ApiRequestError(0, { code: 'X', fieldErrors: [] } as never))
    await settle()

    expect(await listEntries()).toHaveLength(0)
  })

  describe('when the connection or the screen changes', () => {
    const online = {
      doctorId: 5,
      name: 'Doctor 5',
      title: null,
      room: '2',
      from: '08:00:00',
      to: '12:00:00',
      onDuty: true,
      waiting: 0,
      estimatedWaitMinutes: 0,
    }
    const listed = { id: 3, pid: 'PID-T3', name: 'Sample Three', patientType: 'NON_PAYING' }

    beforeEach(() => {
      setOnline(true)
      api.doctors.mockResolvedValue([online])
      patientsApi.search.mockResolvedValue({ items: [listed], totalItems: 1 })
    })

    it('keeps the chosen doctor through an idle lock', async () => {
      const wrapper = await open()
      await wrapper.find('[data-test="doctor-5"] input').setValue(true)
      api.doctors.mockClear()

      useAuthStore().locked = true
      await settle()
      useAuthStore().locked = false
      await settle()

      const input = wrapper.find('[data-test="doctor-5"] input').element as HTMLInputElement
      expect(input.checked).toBe(true)
      expect(api.doctors).not.toHaveBeenCalled()
    })

    it('refuses a second token online while the offline one still waits', async () => {
      await addEntry({ entity: 'visit', type: 'opd.walk-in', payload: { pid: 'PID-T3' } })
      const wrapper = await open()

      await find(wrapper, 'three')
      await issue(wrapper, '3')

      expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
      expect(api.walkIn).not.toHaveBeenCalled()
    })

    it('queues the walk-in when the server does not answer although the network is up', async () => {
      const gone = () => new ApiRequestError(503, { code: 'X' } as never)
      api.doctors.mockRejectedValue(gone())
      patientsApi.search.mockRejectedValue(gone())
      api.walkIn.mockRejectedValue(gone())
      const wrapper = await open()

      await find(wrapper, 'three')
      await issue(wrapper, '3')

      expect(wrapper.find('[data-test="done"]').text()).toContain('W-REC1-001')
      expect(await queued()).toHaveLength(1)
    })

    it('still queues when the connection drops while the token is being issued', async () => {
      let fail!: (error: unknown) => void
      api.walkIn.mockReturnValue(new Promise((_, reject) => (fail = reject)))
      const wrapper = await open()
      await find(wrapper, 'three')
      await issue(wrapper, '3')

      setOnline(false)
      await settle()
      fail(new ApiRequestError(0, { code: 'X' } as never))
      await settle()

      expect(wrapper.find('[data-test="done"]').text()).toContain('W-REC1-001')
      expect((await queued())[0]!.payload).toMatchObject({ doctorId: 5 })
    })

    it('shows a server error instead of queueing', async () => {
      api.walkIn.mockRejectedValue(new ApiRequestError(500, { code: 'X' } as never))
      const wrapper = await open()

      await find(wrapper, 'three')
      await issue(wrapper, '3')

      expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
      expect(await queued()).toHaveLength(0)
    })

    it('does not queue a walk-in under another user who signed in while it was waiting', async () => {
      let fail!: (error: unknown) => void
      api.walkIn.mockReturnValue(new Promise((_, reject) => (fail = reject)))
      const wrapper = await open()
      await find(wrapper, 'three')
      await issue(wrapper, '3')

      const next = testUser({ id: 'u-next', username: 'next.user' })
      closeVault()
      await openVault({ id: next.id, username: next.username }, 'pw')
      useAuthStore().user = next
      await settle()
      fail(new ApiRequestError(0, { code: 'X' } as never))
      await settle()

      expect(await listEntries()).toHaveLength(0)
    })

    it('drops a server search that answers after the connection is gone', async () => {
      let answer!: (page: unknown) => void
      patientsApi.search.mockReturnValue(new Promise((resolve) => (answer = resolve)))
      const wrapper = await open()
      await find(wrapper, 'three')

      setOnline(false)
      await settle()
      answer({ items: [listed], totalItems: 1 })
      await settle()

      expect(wrapper.find('[data-test="patient-3"]').exists()).toBe(false)
    })
  })
})

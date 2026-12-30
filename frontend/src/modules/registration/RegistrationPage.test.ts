import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'
import { VCheckbox, VSelect, VTextField, VTextarea } from 'vuetify/components'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { loadDevice, saveDevice } from '../../core/offline/device'
import { listEntries, readEntry } from '../../core/offline/outbox'
import { closeVault, openVault } from '../../core/offline/vault'
import { resetOfflineStore } from '../../test/offline'
import { testUser } from '../../test/mountApp'
import type { ReferenceDataApi } from '../reference-data/api'
import type { RegistrationApi } from './api'
import { PREVIEW_DELAY_MS } from './form'
import RegistrationPage from './RegistrationPage.vue'

vi.mock('../../core/offline/uploadService', () => ({ kickUpload: vi.fn() }))

const t = messages.en.registration

const match = {
  pid: 'PID-T1',
  firstName: 'Ann',
  lastName: 'Sample',
  score: 85,
  reasons: ['SAME_NAME'],
}

function fakeApi(overrides: Partial<Record<keyof RegistrationApi, unknown>> = {}) {
  return {
    previewDuplicates: vi.fn().mockResolvedValue([match]),
    privacyNotice: vi.fn().mockResolvedValue({
      version: 4,
      approved: false,
      text: { en: 'Notice', si: 'Notice', ta: 'Notice' },
    }),
    register: vi.fn().mockResolvedValue({ id: 1, pid: 'PID-T9', quickRegistered: false }),
    ...overrides,
  } as unknown as RegistrationApi & Record<string, ReturnType<typeof vi.fn>>
}

const referenceApi = () => ({
  getList: vi.fn().mockResolvedValue({ key: 'x', name: 'x', items: [] }),
})

const Stub = { template: '<div />' }

async function mountPage(
  api = fakeApi(),
  refApi = referenceApi(),
  permissions = ['patient.create', 'patient.view'],
) {
  const pinia = createPinia()
  useAuthStore(pinia).apply({
    accessToken: 'a',
    refreshToken: 'r',
    user: testUser({ permissions }),
  })
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: Stub },
      { path: '/patients/:id', name: 'patient-profile', component: Stub },
      { path: '/walk-in', name: 'walk-in', component: Stub },
      { path: '/appointments', name: 'appointments', component: Stub },
    ],
  })
  await router.push('/')
  const wrapper = mount(RegistrationPage, {
    props: { api, referenceApi: refApi as unknown as ReferenceDataApi },
    global: { plugins: [pinia, createAppVuetify(), createAppI18n('en'), router] },
    attachTo: document.body,
  })
  await flushPromises()
  return Object.assign(wrapper, { router })
}

type Wrapper = Awaited<ReturnType<typeof mountPage>>

async function set(wrapper: Wrapper, label: string, value: unknown) {
  // A VSelect holds a VTextField with the same label, so selects are searched first.
  const field = [VSelect, VCheckbox, VTextarea, VTextField]
    .flatMap((type) => wrapper.findAllComponents(type))
    .find((c) => c.props('label') === label)
  if (!field) throw new Error(`No field labelled ${label}`)
  field.vm.$emit('update:modelValue', value)
  await flushPromises()
}

async function click(wrapper: Wrapper, name: string) {
  await wrapper.get(`[data-test="${name}"]`).trigger('click')
  await flushPromises()
}

async function fillToPrivacy(wrapper: Wrapper) {
  await set(wrapper, t.field.firstName, 'Ann')
  await set(wrapper, t.field.sexCode, 'F')
  await set(wrapper, t.field.ageYears, '40')
  await click(wrapper, 'next')
  await set(wrapper, t.field.mobile, '0700000000')
  await set(wrapper, t.field.language, 'EN')
  await set(wrapper, t.field.address, '1 Sample Road')
  await click(wrapper, 'next')
  await set(wrapper, t.field.contactName, 'Bo')
  await set(wrapper, t.field.relationshipCode, 'SPOUSE')
  await set(wrapper, t.field.contactPhone, '0700000001')
  await set(wrapper, t.field.patientType, 'PAYING')
  await set(wrapper, t.field.allergyStatus, 'NONE_KNOWN')
  await click(wrapper, 'next')
  await set(wrapper, t.field.signed, true)
  await set(wrapper, t.field.signedBy, 'PATIENT')
}

function setOnline(value: boolean) {
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(value)
  window.dispatchEvent(new Event(value ? 'online' : 'offline'))
}

// Only the preview delay is faked: the local database runs on the other timer functions.
beforeEach(() => vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] }))

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
  document.body.innerHTML = ''
})

async function waitForPreview() {
  await vi.advanceTimersByTimeAsync(PREVIEW_DELAY_MS)
  await flushPromises()
}

describe('registration wizard', () => {
  it('stays on a step until its required fields are filled', async () => {
    const wrapper = await mountPage()
    await click(wrapper, 'next')
    expect(wrapper.get('[data-test="problems"]').text()).toContain(t.field.firstName)
    expect(wrapper.text()).toContain(t.field.sexCode)
    expect(wrapper.find('[data-test="save"]').exists()).toBe(false)
  })

  it('shows likely duplicates after a pause in typing, with the no-merge note', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await set(wrapper, t.field.firstName, 'An')
    await set(wrapper, t.field.firstName, 'Ann')
    expect(api.previewDuplicates).not.toHaveBeenCalled()
    await waitForPreview()
    expect(api.previewDuplicates).toHaveBeenCalledTimes(1)
    const panel = wrapper.get('[data-test="duplicates"]').text()
    expect(panel).toContain('PID-T1')
    expect(panel).toContain('85')
    expect(panel).toContain(t.neverMerged)
  })

  it('drops an answer that arrives for older input', async () => {
    let answerFirst: (value: unknown) => void = () => {}
    const previewDuplicates = vi
      .fn()
      .mockImplementationOnce(() => new Promise((resolve) => (answerFirst = resolve)))
      .mockResolvedValue([])
    const wrapper = await mountPage(fakeApi({ previewDuplicates }))
    await set(wrapper, t.field.firstName, 'Ann')
    await waitForPreview()
    await set(wrapper, t.field.firstName, 'Zed')
    await waitForPreview()
    answerFirst([match])
    await flushPromises()
    expect(wrapper.find('[data-test="duplicates"]').exists()).toBe(false)
  })

  it('shows what was entered for review before saving', async () => {
    const refApi = referenceApi()
    refApi.getList.mockImplementation(async (key: string) => ({
      key,
      name: key,
      items:
        key === 'gender'
          ? [
              {
                code: 'F',
                labels: { en: 'Female', si: null, ta: null },
                sortOrder: 1,
                active: true,
              },
            ]
          : [],
    }))
    const wrapper = await mountPage(fakeApi(), refApi)
    await fillToPrivacy(wrapper)
    const review = wrapper.get('[data-test="review"]').text()
    for (const value of ['Ann', 'Female', '40', '0700000000', '1 Sample Road', 'Bo']) {
      expect(review).toContain(value)
    }
    expect(review).toContain(t.patientType.PAYING)
    expect(review).toContain(t.allergy.NONE_KNOWN)
  })

  it('does not keep matches for old input once offline', async () => {
    const wrapper = await mountPage()
    await set(wrapper, t.field.firstName, 'Ann')
    await waitForPreview()
    expect(wrapper.find('[data-test="duplicates"]').exists()).toBe(true)
    setOnline(false)
    await set(wrapper, t.field.firstName, 'Zed')
    expect(wrapper.find('[data-test="duplicates"]').exists()).toBe(false)
  })

  it('registers once and shows the PID', async () => {
    let answer: (value: unknown) => void = () => {}
    const register = vi.fn(() => new Promise((resolve) => (answer = resolve)))
    const wrapper = await mountPage(fakeApi({ register }))
    await fillToPrivacy(wrapper)
    await click(wrapper, 'save')
    await click(wrapper, 'save')
    expect(register).toHaveBeenCalledTimes(1)
    answer({ id: 1, pid: 'PID-T9', quickRegistered: false })
    await flushPromises()
    expect(wrapper.get('[data-test="pid"]').text()).toContain('PID-T9')
    await click(wrapper, 'another')
    expect(wrapper.find('[data-test="pid"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="next"]').exists()).toBe(true)
  })

  it('opens the profile of the patient just registered', async () => {
    const register = vi.fn().mockResolvedValue({ id: 7, pid: 'PID-T9', quickRegistered: false })
    const wrapper = await mountPage(fakeApi({ register }))
    await fillToPrivacy(wrapper)
    await click(wrapper, 'save')
    await click(wrapper, 'profile')
    expect(wrapper.router.currentRoute.value.fullPath).toBe('/patients/7')
  })

  it('keeps Open profile disabled for a user who may not view patients', async () => {
    const wrapper = await mountPage(fakeApi(), referenceApi(), ['patient.create'])
    await fillToPrivacy(wrapper)
    await click(wrapper, 'save')
    expect(wrapper.get('[data-test="profile"]').attributes('disabled')).toBeDefined()
  })

  it('opens walk-in for the patient just registered', async () => {
    const register = vi.fn().mockResolvedValue({ id: 7, pid: 'PID-T9', quickRegistered: false })
    const wrapper = await mountPage(fakeApi({ register }), referenceApi(), [
      'patient.create',
      'patient.view',
      'appointment.manage',
    ])
    await fillToPrivacy(wrapper)
    await click(wrapper, 'save')
    await click(wrapper, 'token')
    expect(wrapper.router.currentRoute.value.fullPath).toBe('/walk-in?patient=7')
  })

  it('opens the calendar to book for the patient just registered', async () => {
    const register = vi.fn().mockResolvedValue({ id: 7, pid: 'PID-T9', quickRegistered: false })
    const wrapper = await mountPage(fakeApi({ register }), referenceApi(), [
      'patient.create',
      'patient.view',
      'appointment.manage',
    ])
    await fillToPrivacy(wrapper)
    await click(wrapper, 'save')
    await click(wrapper, 'appointment')
    expect(wrapper.router.currentRoute.value.fullPath).toBe('/appointments?patient=7')
  })

  it.each([
    ['appointment.manage', ['patient.create', 'patient.view']],
    ['patient.view', ['patient.create', 'appointment.manage']],
  ])(
    'keeps the token and appointment buttons disabled without %s',
    async (_missing, permissions) => {
      const wrapper = await mountPage(fakeApi(), referenceApi(), permissions)
      await fillToPrivacy(wrapper)
      await click(wrapper, 'save')
      expect(wrapper.get('[data-test="token"]').attributes('disabled')).toBeDefined()
      expect(wrapper.get('[data-test="appointment"]').attributes('disabled')).toBeDefined()
    },
  )

  it('goes back to the step the server rejected and names the field', async () => {
    const error = new ApiRequestError(400, {
      code: 'VALIDATION_FAILED',
      messageKey: 'error.validation',
      traceId: '',
      fieldErrors: [{ field: 'mobile', messageKey: 'validation.PhoneDigits' }],
    })
    const wrapper = await mountPage(fakeApi({ register: vi.fn().mockRejectedValue(error) }))
    await fillToPrivacy(wrapper)
    await click(wrapper, 'save')
    const problems = wrapper.get('[data-test="problems"]').text()
    expect(problems).toContain(t.field.mobile)
    expect(problems).toContain(messages.en.validation.PhoneDigits)
    expect(wrapper.find('[data-test="save"]').exists()).toBe(false)
  })

  it('keeps what was typed when saving fails', async () => {
    const register = vi.fn().mockRejectedValue(new ApiRequestError(500, UNKNOWN_ERROR))
    const wrapper = await mountPage(fakeApi({ register }))
    await fillToPrivacy(wrapper)
    await click(wrapper, 'save')
    expect(wrapper.get('[data-test="error"]').text()).toContain(messages.en.error.unknown)
    await click(wrapper, 'save')
    expect(register.mock.calls[1]![0]).toMatchObject({ firstName: 'Ann' })
  })

  it('shows the offline banner and blocks saving while offline', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await fillToPrivacy(wrapper)
    setOnline(false)
    await flushPromises()
    expect(wrapper.get('[data-test="offline"]').text()).toContain(t.offline)
    expect(wrapper.get('[data-test="save"]').attributes('disabled')).toBeDefined()
    setOnline(true)
    await flushPromises()
    expect(wrapper.get('[data-test="save"]').attributes('disabled')).toBeUndefined()
  })

  it('says so when a list cannot be loaded and retries', async () => {
    const refApi = referenceApi()
    refApi.getList.mockRejectedValueOnce(new Error('down'))
    const wrapper = await mountPage(fakeApi(), refApi)
    const calls = refApi.getList.mock.calls.length
    await click(wrapper, 'retry-lists')
    expect(refApi.getList.mock.calls.length).toBeGreaterThan(calls)
    expect(wrapper.find('[data-test="retry-lists"]').exists()).toBe(false)
  })

  describe('on a computer set up for offline work', () => {
    beforeEach(async () => {
      vi.useRealTimers() // the store works on real timers
      closeVault()
      await resetOfflineStore()
      await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
      await openVault(testUser({ permissions: [] }), 'pw')
      await loadDevice()
    })

    const noAnswer = (status: number) =>
      vi.fn().mockRejectedValue(new ApiRequestError(status, UNKNOWN_ERROR))

    async function queuedPayloads() {
      const entries = await Promise.all((await listEntries()).map(readEntry))
      return entries.map((e) => ({ type: e.type, payload: JSON.parse(e.payload!) }))
    }

    async function saveAndWait(wrapper: Wrapper) {
      await click(wrapper, 'save')
      await vi.waitFor(() => expect(wrapper.find('[data-test="queued"]').exists()).toBe(true))
    }

    it('queues the registration while offline and shows the temporary number', async () => {
      const api = fakeApi()
      const wrapper = await mountPage(api)
      await fillToPrivacy(wrapper)
      setOnline(false)
      await flushPromises()
      expect(wrapper.get('[data-test="offline"]').text()).toContain(t.offlineQueue)
      await saveAndWait(wrapper)
      expect(wrapper.get('[data-test="queued"]').text()).toContain('TMP-REC1-0001')
      expect(wrapper.find('[data-test="token"]').exists()).toBe(false)
      expect(api.register).not.toHaveBeenCalled()
      expect(await queuedPayloads()).toEqual([
        {
          type: 'patient.register',
          payload: {
            tempNumber: 'TMP-REC1-0001',
            quick: false,
            registration: expect.objectContaining({ firstName: 'Ann', mobile: '0700000000' }),
          },
        },
      ])
    })

    it('queues in an offline session even when the browser says it is online', async () => {
      const api = fakeApi()
      const wrapper = await mountPage(api)
      await fillToPrivacy(wrapper)
      useAuthStore().applyOffline(testUser({ permissions: ['patient.create'] }))
      await flushPromises()
      await saveAndWait(wrapper)
      expect(api.register).not.toHaveBeenCalled()
      expect(await queuedPayloads()).toHaveLength(1)
    })

    it.each([0, 502, 503, 504])('queues when the server gives no answer (%i)', async (status) => {
      const wrapper = await mountPage(fakeApi({ register: noAnswer(status) }))
      await fillToPrivacy(wrapper)
      await saveAndWait(wrapper)
      expect(await queuedPayloads()).toHaveLength(1)
    })

    it('saves directly while the server answers, queuing nothing', async () => {
      const api = fakeApi()
      const wrapper = await mountPage(api)
      await fillToPrivacy(wrapper)
      await click(wrapper, 'save')
      expect(wrapper.get('[data-test="pid"]').text()).toContain('PID-T9')
      expect(await listEntries()).toEqual([])
    })

    it('shows the server error and queues nothing when the server answers with one', async () => {
      const wrapper = await mountPage(fakeApi({ register: noAnswer(500) }))
      await fillToPrivacy(wrapper)
      await click(wrapper, 'save')
      expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
      expect(await listEntries()).toEqual([])
    })

    it('does not queue under another user who signed in while the save was waiting', async () => {
      let fail: (reason: unknown) => void = () => {}
      const register = vi.fn(() => new Promise((_, reject) => (fail = reject)))
      const wrapper = await mountPage(fakeApi({ register }))
      await fillToPrivacy(wrapper)
      await click(wrapper, 'save')
      const other = { ...testUser({ permissions: ['patient.create'] }), id: 'someone-else' }
      useAuthStore().apply({ accessToken: 'b', refreshToken: 's', user: other })
      await openVault(other, 'pw2')
      fail(new ApiRequestError(0, UNKNOWN_ERROR))
      await flushPromises()
      await vi.waitFor(() => expect(wrapper.find('[data-test="error"]').exists()).toBe(true))
      expect(await listEntries()).toEqual([])
    })
  })
})

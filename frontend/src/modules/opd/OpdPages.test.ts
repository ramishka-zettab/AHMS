import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Component } from 'vue'
import { createMemoryHistory } from 'vue-router'
import { createAppRouter } from '../../app/router'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { testUser } from '../../test/mountApp'
import QuickRegisterForm from './QuickRegisterForm.vue'
import VisitsPage from './VisitsPage.vue'
import WalkInPage from './WalkInPage.vue'

const doctor = (id: number, onDuty = true) => ({
  doctorId: id,
  name: `Doctor ${id}`,
  title: null,
  room: '2',
  from: '08:00:00',
  to: '12:00:00',
  onDuty,
  waiting: 3,
  estimatedWaitMinutes: 30,
})

const row = (id: number, overrides = {}) => ({
  visitId: id,
  visitNo: `V-${id}`,
  arrivedAt: '2027-01-04T03:30:00Z',
  tokenNo: `W-00${id}`,
  patientId: id,
  pid: `PID-T${id}`,
  patientName: `Sample ${id}`,
  doctorId: 5,
  doctorName: 'Doctor 5',
  room: '2',
  visitType: 'PAYING',
  status: 'WAITING',
  billing: 'OPEN',
  ...overrides,
})

/** A quick-registration API whose notice cannot be read. */
const noNotice = { privacyNotice: () => Promise.reject(new Error('no answer')) }

function fakeApi(overrides: Record<string, unknown> = {}) {
  return {
    doctors: vi.fn().mockResolvedValue([doctor(5), doctor(6, false)]),
    walkIn: vi.fn().mockResolvedValue({
      ticket: {
        tokenId: 9,
        tokenNo: 'W-009',
        room: '2',
        date: '2027-01-04',
        issuedAt: '2027-01-04T03:30:00Z',
      },
      ahead: 3,
      estimatedWaitMinutes: 30,
    }),
    today: vi.fn().mockResolvedValue({
      summary: { visits: 2, paying: 1, nonPaying: 1, notBilled: 1 },
      visits: [
        row(1, { status: 'COMPLETED', billing: 'TO_BILL' }),
        row(2, { visitType: 'NON_PAYING', billing: 'NO_CHARGE' }),
      ],
    }),
    ...overrides,
  }
}

const patientsApi = {
  search: vi.fn().mockResolvedValue({
    items: [{ id: 3, pid: 'PID-T3', name: 'Sample 3', patientType: 'NON_PAYING' }],
  }),
}
const referenceApi = { getList: vi.fn().mockResolvedValue({ items: [] }) }

async function mountPage(component: Component, props: Record<string, unknown>, location?: string) {
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().apply({
    accessToken: 'test-access',
    refreshToken: 'test-refresh',
    user: testUser({ permissions: ['appointment.manage', 'patient.view', 'patient.create'] }),
  })
  const router = createAppRouter(createMemoryHistory())
  if (location) await router.push(location)
  const wrapper = mount(component, {
    props,
    global: {
      plugins: [pinia, createAppVuetify(), createAppI18n('en'), router],
    },
    attachTo: document.body,
  })
  await flushPromises()
  return Object.assign(wrapper, { router })
}

const walkIn = (api = fakeApi()) =>
  mountPage(WalkInPage, { api, patientsApi, referenceApi, quickApi: noNotice })

async function pickPatientAndDoctor(wrapper: Awaited<ReturnType<typeof walkIn>>) {
  await wrapper.find('[data-test="query"] input').setValue('Sam')
  await wrapper.find('[data-test="search-form"]').trigger('submit')
  await flushPromises()
  await wrapper.find('[data-test="patient-3"]').trigger('click')
  await wrapper.find('[data-test="doctor-5"] input').setValue(true)
  await flushPromises()
}

const issueDisabled = (wrapper: Awaited<ReturnType<typeof walkIn>>) =>
  wrapper.find('[data-test="issue"]').attributes('disabled') !== undefined

beforeEach(() => sessionStorage.clear())
afterEach(() => {
  vi.restoreAllMocks()
  document.body.innerHTML = ''
})

describe('walk-in for a patient passed in the address', () => {
  const details = {
    id: 7,
    pid: 'PID-T7',
    firstName: 'Sample',
    lastName: 'Seven',
    patientType: 'PAYING',
  }
  const open = (location: string, get = vi.fn().mockResolvedValue(details)) =>
    mountPage(
      WalkInPage,
      { api: fakeApi(), patientsApi: { ...patientsApi, get }, referenceApi, quickApi: noNotice },
      location,
    )

  it('chooses that patient and takes the id out of the address', async () => {
    const get = vi.fn().mockResolvedValue(details)
    const wrapper = await open('/walk-in?patient=7', get)
    expect(get).toHaveBeenCalledWith(7)
    const chosen = wrapper.find('[data-test="chosen"]').text()
    expect(chosen).toContain('Sample Seven')
    expect(chosen).toContain('PID-T7')
    await vi.waitFor(() => expect(wrapper.router.currentRoute.value.fullPath).toBe('/walk-in'))
    wrapper.unmount()
  })

  it('shows the error and leaves the search open when the patient cannot be loaded', async () => {
    const get = vi.fn().mockRejectedValue(new ApiRequestError(404, UNKNOWN_ERROR))
    const wrapper = await open('/walk-in?patient=7', get)
    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="query"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('ignores a value that is not a patient id', async () => {
    const get = vi.fn()
    const wrapper = await open('/walk-in?patient=abc', get)
    expect(get).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="query"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('keeps an open quick registration when the passed patient arrives late', async () => {
    let answer: (value: typeof details) => void = () => {}
    const get = vi.fn().mockReturnValue(new Promise((resolve) => (answer = resolve)))
    const wrapper = await open('/walk-in?patient=7', get)
    await wrapper.find('[data-test="quick"]').trigger('click')
    answer(details)
    await flushPromises()
    expect(wrapper.findComponent(QuickRegisterForm).exists()).toBe(true)
    expect(wrapper.find('[data-test="chosen"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('shows no late load error once the user has picked a patient', async () => {
    let fail: (error: unknown) => void = () => {}
    const get = vi.fn().mockReturnValue(new Promise((_, reject) => (fail = reject)))
    const wrapper = await open('/walk-in?patient=7', get)
    await wrapper.find('[data-test="query"] input').setValue('Sam')
    await wrapper.find('[data-test="search-form"]').trigger('submit')
    await flushPromises()
    await wrapper.find('[data-test="patient-3"]').trigger('click')
    fail(new ApiRequestError(404, UNKNOWN_ERROR))
    await flushPromises()
    expect(wrapper.find('[data-test="error"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('keeps a patient the user picked while the passed one was still loading', async () => {
    let answer: (value: typeof details) => void = () => {}
    const get = vi.fn().mockReturnValue(new Promise((resolve) => (answer = resolve)))
    const wrapper = await open('/walk-in?patient=7', get)
    await wrapper.find('[data-test="query"] input').setValue('Sam')
    await wrapper.find('[data-test="search-form"]').trigger('submit')
    await flushPromises()
    await wrapper.find('[data-test="patient-3"]').trigger('click')
    answer(details)
    await flushPromises()
    expect(wrapper.find('[data-test="chosen"]').text()).toContain('PID-T3')
    wrapper.unmount()
  })
})

describe('walk-in check-in', () => {
  it('needs a patient and a doctor, and disables a doctor who is not in today', async () => {
    const wrapper = await walkIn()
    expect(issueDisabled(wrapper)).toBe(true)
    expect(wrapper.find('[data-test="doctor-6"] input').attributes('disabled')).toBeDefined()
    await pickPatientAndDoctor(wrapper)
    expect(issueDisabled(wrapper)).toBe(false)
    wrapper.unmount()
  })

  it('writes the title with the doctor name, not as a separate item', async () => {
    const api = fakeApi({ doctors: vi.fn().mockResolvedValue([{ ...doctor(5), title: 'Dr.' }]) })
    const wrapper = await walkIn(api)
    expect(wrapper.find('[data-test="doctor-5"]').text()).toContain('Dr. Doctor 5 · ')
    wrapper.unmount()
  })

  it('issues a token with the patient default type and shows the wait', async () => {
    const api = fakeApi()
    const wrapper = await walkIn(api)
    await pickPatientAndDoctor(wrapper)
    await wrapper.find('[data-test="complaint"] textarea').setValue('  Knee pain ')
    await wrapper.find('[data-test="visit-form"]').trigger('submit')
    await flushPromises()
    expect(api.walkIn).toHaveBeenCalledWith({
      patientId: 3,
      doctorId: 5,
      visitType: 'NON_PAYING',
      reason: null,
      complaint: 'Knee pain',
    })
    expect(wrapper.find('[data-test="done"]').text()).toContain('W-009')
    wrapper.unmount()
  })

  it('says when the patient already has an open visit', async () => {
    const api = fakeApi({
      walkIn: vi.fn().mockRejectedValue(new ApiRequestError(409, UNKNOWN_ERROR)),
    })
    const wrapper = await walkIn(api)
    await pickPatientAndDoctor(wrapper)
    await wrapper.find('[data-test="visit-form"]').trigger('submit')
    await flushPromises()
    expect(wrapper.find('[data-test="error"]').text()).toContain(messages.en.walkIn.openVisit)
    wrapper.unmount()
  })

  it('cannot issue while offline', async () => {
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const wrapper = await walkIn()
    expect(wrapper.find('[data-test="offline"]').exists()).toBe(true)
    expect(issueDisabled(wrapper)).toBe(true)
    wrapper.unmount()
  })
})

describe("today's visits", () => {
  it('shows the four figures and each billing state, and filters by search', async () => {
    const wrapper = await mountPage(VisitsPage, { api: fakeApi() })
    expect(wrapper.find('[data-test="kpi-notBilled"]').text()).toContain('1')
    expect(wrapper.find('[data-test="visit-1"]').text()).toContain(
      messages.en.visits.billing.TO_BILL,
    )
    expect(wrapper.find('[data-test="visit-2"]').text()).toContain(
      messages.en.visits.billing.NO_CHARGE,
    )
    await wrapper.find('[data-test="search"] input').setValue('w-002')
    expect(wrapper.find('[data-test="visit-1"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="visit-2"]').exists()).toBe(true)
    wrapper.unmount()
  })
})

describe("today's visits, patient link", () => {
  it('keeps the patient name as it was registered, not in button capitals', async () => {
    const wrapper = await mountPage(VisitsPage, { api: fakeApi() })
    expect(wrapper.find('[data-test="visit-1"] .v-btn').classes()).toContain('text-none')
    wrapper.unmount()
  })
})

describe('walk-in check-in, changing patient', () => {
  it('does not carry the complaint over to the next patient chosen', async () => {
    const api = fakeApi()
    const wrapper = await walkIn(api)
    await pickPatientAndDoctor(wrapper)
    await wrapper.find('[data-test="complaint"] textarea').setValue('Knee pain')
    await wrapper.find('[data-test="change"]').trigger('click')
    await pickPatientAndDoctor(wrapper)
    await wrapper.find('[data-test="visit-form"]').trigger('submit')
    await flushPromises()
    expect(api.walkIn).toHaveBeenCalledWith(expect.objectContaining({ complaint: null }))
    wrapper.unmount()
  })

  it('cannot change the patient while the token is being issued', async () => {
    const api = fakeApi({ walkIn: vi.fn().mockReturnValue(new Promise(() => {})) })
    const wrapper = await walkIn(api)
    await pickPatientAndDoctor(wrapper)
    await wrapper.find('[data-test="visit-form"]').trigger('submit')
    expect(wrapper.find('[data-test="change"]').attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })
})

describe("today's visits, search box", () => {
  it('still lists everything after the search is cleared', async () => {
    const wrapper = await mountPage(VisitsPage, { api: fakeApi() })
    await wrapper.find('[data-test="search"] input').setValue('w-002')
    wrapper.findComponent({ name: 'VTextField' }).vm.$emit('update:modelValue', null)
    await flushPromises()
    expect(wrapper.find('[data-test="visit-1"]').exists()).toBe(true)
    wrapper.unmount()
  })
})

describe('quick registration', () => {
  async function fillAndSave(quickApi: object, signer: string) {
    const wrapper = await mountPage(QuickRegisterForm, { api: quickApi, referenceApi })
    await wrapper.find('[data-test="firstName"] input').setValue(' Sample ')
    await wrapper.find('[data-test="lastName"] input').setValue('Person')
    await wrapper.find('[data-test="age"] input').setValue('40')
    await wrapper.find('[data-test="mobile"] input').setValue('0000000000')
    const signedBy = wrapper
      .findAllComponents({ name: 'VSelect' })
      .find((s) => s.props('label') === messages.en.registration.field.signedBy)!
    signedBy.vm.$emit('update:modelValue', 'GUARDIAN')
    await flushPromises()
    await wrapper.find('[data-test="guardianName"] input').setValue('Other Person')
    signedBy.vm.$emit('update:modelValue', signer)
    await flushPromises()
    await wrapper.find('[data-test="quick-form"]').trigger('submit')
    await flushPromises()
    return wrapper
  }

  const saved = () => ({
    privacyNotice: vi.fn().mockResolvedValue({
      version: 4,
      approved: false,
      text: { en: 'Notice', si: 'Notice', ta: 'Notice' },
    }),
    registerQuick: vi.fn().mockResolvedValue({ id: 8, pid: 'PID-T8' }),
  })

  it('sends the typed details and hands back the new patient', async () => {
    const quickApi = saved()
    const wrapper = await fillAndSave(quickApi, 'GUARDIAN')
    expect(quickApi.registerQuick).toHaveBeenCalledWith(
      expect.objectContaining({
        firstName: 'Sample',
        lastName: 'Person',
        ageYears: 40,
        privacyNotice: {
          signed: false,
          signedBy: 'GUARDIAN',
          guardianName: 'Other Person',
          guardianRelationshipCode: null,
          noticeVersion: 4,
          photoConsent: false,
          researchConsent: false,
        },
      }),
    )
    expect(wrapper.emitted('registered')![0]![0]).toMatchObject({
      id: 8,
      pid: 'PID-T8',
      name: 'Sample Person',
    })
    wrapper.unmount()
  })

  it('sends no guardian name when the patient signs', async () => {
    const quickApi = saved()
    const wrapper = await fillAndSave(quickApi, 'PATIENT')
    expect(quickApi.registerQuick).toHaveBeenCalledWith(
      expect.objectContaining({
        privacyNotice: {
          signed: false,
          signedBy: 'PATIENT',
          guardianName: null,
          guardianRelationshipCode: null,
          noticeVersion: 4,
          photoConsent: false,
          researchConsent: false,
        },
      }),
    )
    wrapper.unmount()
  })

  it("shows the server's field errors", async () => {
    const refused = new ApiRequestError(400, {
      ...UNKNOWN_ERROR,
      fieldErrors: [{ field: 'mobile', messageKey: 'validation.PhoneDigits' }],
    })
    const wrapper = await fillAndSave(
      { ...saved(), registerQuick: vi.fn().mockRejectedValue(refused) },
      'PATIENT',
    )
    expect(wrapper.text()).toContain(messages.en.validation.PhoneDigits)
    expect(wrapper.emitted('registered')).toBeUndefined()
    wrapper.unmount()
  })
})

describe('walk-in check-in, search and type', () => {
  it('says when not every match is listed', async () => {
    const many = {
      search: vi.fn().mockResolvedValue({
        items: [{ id: 3, pid: 'PID-T3', name: 'Sample 3', patientType: 'PAYING' }],
        totalItems: 25,
      }),
    }
    const wrapper = await mountPage(WalkInPage, {
      api: fakeApi(),
      patientsApi: many,
      referenceApi,
      quickApi: noNotice,
    })
    await wrapper.find('[data-test="query"] input').setValue('Sam')
    await wrapper.find('[data-test="search-form"]').trigger('submit')
    await flushPromises()
    expect(wrapper.find('[data-test="more"]').text()).toBe(messages.en.walkIn.moreMatches)
    wrapper.unmount()
  })

  it('asks for a reason when the type is changed, and sends it', async () => {
    const api = fakeApi()
    const wrapper = await walkIn(api)
    await pickPatientAndDoctor(wrapper)
    expect(wrapper.find('[data-test="reason"]').exists()).toBe(false)
    wrapper.findAllComponents({ name: 'VSelect' })[0]!.vm.$emit('update:modelValue', 'PAYING')
    await flushPromises()
    expect(issueDisabled(wrapper)).toBe(true)
    await wrapper.find('[data-test="reason"] input').setValue(' Asked to pay ')
    await wrapper.find('[data-test="visit-form"]').trigger('submit')
    await flushPromises()
    expect(api.walkIn).toHaveBeenCalledWith(
      expect.objectContaining({ visitType: 'PAYING', reason: 'Asked to pay' }),
    )
    wrapper.unmount()
  })
})

describe("today's visits, filters", () => {
  it.each([
    [0, 'NON_PAYING', 2, 1],
    [1, 'COMPLETED', 1, 2],
  ])('filters with select %i set to %s', async (index, value, shown, hidden) => {
    const wrapper = await mountPage(VisitsPage, { api: fakeApi() })
    wrapper.findAllComponents({ name: 'VSelect' })[index]!.vm.$emit('update:modelValue', value)
    await flushPromises()
    expect(wrapper.find(`[data-test="visit-${shown}"]`).exists()).toBe(true)
    expect(wrapper.find(`[data-test="visit-${hidden}"]`).exists()).toBe(false)
    wrapper.unmount()
  })
})

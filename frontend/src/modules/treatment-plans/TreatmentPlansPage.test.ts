import { DOMWrapper, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError, NETWORK_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages, type LocaleCode } from '../../core/i18n'
import { menuLabels, mountApp, testUser } from '../../test/mountApp'
import type { PatientPlans, Plan, PlanVersion, TreatmentPlansApi } from './api'
import TreatmentPlansPage from './TreatmentPlansPage.vue'

const m = messages.en.treatmentPlans
const version = (over: Partial<PlanVersion> = {}): PlanVersion => ({
  version: 2,
  startDate: '2027-01-04',
  entitlementId: 9,
  createdAt: '2027-01-02T04:00:00Z',
  lines: [
    {
      id: 1,
      therapyId: 5,
      therapyNameEn: 'Test therapy',
      therapyNameSi: 'පරීක්ෂණ ප්‍රතිකාරය',
      therapyNameTa: null,
      fromDay: 1,
      toDay: 3,
      frequency: 'DAILY',
      time: '09:30:00',
    },
  ],
  ...over,
})
const plan = (over: Partial<Plan> = {}): Plan => ({
  id: 7,
  admissionNo: null,
  versions: [version()],
  comparison: {
    plannedDays: 3,
    separateDays: 1,
    days: [
      { date: '2027-01-04', state: 'USED' },
      { date: '2027-01-05', state: 'IN_PACKAGE' },
      { date: '2027-01-06', state: 'SEPARATE' },
    ],
  },
  ...over,
})
const patient = (over: Partial<PatientPlans> = {}): PatientPlans => ({
  pid: 'TEST-1',
  patientName: 'Test Patient',
  sexCode: 'FEMALE',
  admissionNo: null,
  packages: [
    {
      id: 9,
      entitlementNo: 'PKS-000009',
      nameEn: 'Test package',
      nameSi: null,
      nameTa: null,
      sessionsTotal: 2,
      sessionsUsed: 1,
      validFrom: '2027-01-01',
      validTo: '2027-01-30',
    },
  ],
  therapies: [
    {
      id: 5,
      nameEn: 'Test therapy',
      nameSi: null,
      nameTa: null,
      durationMinutes: 60,
      roomType: 'TEST',
      staffCount: 1,
    },
  ],
  plans: [plan()],
  ...over,
})
const fakeApi = (found = patient(), over: Partial<TreatmentPlansApi> = {}): TreatmentPlansApi => ({
  lookup: vi.fn().mockResolvedValue(found),
  create: vi.fn().mockResolvedValue(undefined),
  change: vi.fn().mockResolvedValue(undefined),
  ...over,
})
const refusal = (status: number, fieldErrors: { field: string; messageKey: string }[] = []) =>
  new ApiRequestError(status, { code: 'X', messageKey: 'x', fieldErrors, traceId: 't' })

const body = () => new DOMWrapper(document.body)
async function submit(form: string) {
  await body().find(`[data-test="${form}"]`).trigger('submit')
  await flushPromises()
}
async function open(api = fakeApi(), locale: LocaleCode = 'en') {
  const wrapper = mount(TreatmentPlansPage, {
    props: { api },
    attachTo: document.body,
    global: { plugins: [createPinia(), createAppVuetify(), createAppI18n(locale)] },
  })
  await wrapper.find('[data-test="pid"] input').setValue(' TEST-1 ')
  await submit('find')
  return { wrapper, api }
}
function choose(wrapper: VueWrapper, field: string, value: string | number) {
  wrapper
    .findAllComponents({ name: 'VSelect' })
    .find((found) => found.attributes('data-test') === field)
    ?.setValue(value)
}
const type = (field: string, text: string) =>
  body().find(`[data-test="plan-dialog"] [data-test="${field}"] input`).setValue(text)
async function fillNew(wrapper: VueWrapper) {
  await wrapper.find('[data-test="add"]').trigger('click')
  await type('start-date', '2027-01-04')
  choose(wrapper, 'package', 9)
  choose(wrapper, 'therapy', 5)
  choose(wrapper, 'frequency', 'ALTERNATE_DAYS')
  await type('to-day', '7')
  await type('time', '09:30')
  await flushPromises()
}

afterEach(() => {
  vi.restoreAllMocks()
  window.dispatchEvent(new Event('online'))
  document.body.innerHTML = ''
})

describe('treatment plans', () => {
  it('shows a plan against its package, and flags the days charged separately', async () => {
    const { wrapper, api } = await open()
    expect(api.lookup).toHaveBeenCalledWith('TEST-1')
    expect(wrapper.find('[data-test="patient"]').text()).toBe('Test Patient (TEST-1)')
    const line = wrapper.find('[data-test="plan-line"]').text()
    for (const part of ['Test therapy', m.frequency.DAILY, '09:30']) expect(line).toContain(part)
    expect(wrapper.find('[data-test="package-line"]').text()).toContain('PKS-000009')
    expect(wrapper.find('[data-test="separate"]').exists()).toBe(true)
    const days = wrapper.findAll('[data-test="day"]').map((day) => day.text())
    expect(days).toHaveLength(3)
    expect(days[2]).toContain(m.dayState.SEPARATE)
  })

  it('shows therapies and days in the chosen language', async () => {
    const { wrapper } = await open(fakeApi(), 'si')
    expect(wrapper.find('[data-test="plan-line"]').text()).toContain('පරීක්ෂණ ප්‍රතිකාරය')
    expect(wrapper.find('[data-test="day"]').text()).toContain(
      messages.si.treatmentPlans.dayState.USED,
    )
  })

  it('keeps earlier versions to read', async () => {
    const versions = [version(), version({ version: 1, startDate: '2027-01-03' })]
    const { wrapper } = await open(fakeApi(patient({ plans: [plan({ versions })] })))
    expect(wrapper.find('[data-test="earlier"]').text()).toContain('Test therapy')
  })

  it('enters a plan, and sends one key for every try', async () => {
    const create = vi.fn().mockRejectedValueOnce(refusal(0)).mockResolvedValueOnce(undefined)
    const { wrapper, api } = await open(fakeApi(patient({ plans: [] }), { create }))
    expect(wrapper.find('[data-test="empty"]').exists()).toBe(true)
    await fillNew(wrapper)
    await submit('plan-form')
    expect(body().find('[data-test="form-error"]').exists()).toBe(true)
    await submit('plan-form')
    expect(create.mock.calls[1]).toEqual(create.mock.calls[0])
    expect(create.mock.calls[0]![0]).toBe('TEST-1')
    expect(create.mock.calls[0]![2]).toEqual({
      startDate: '2027-01-04',
      entitlementId: 9,
      lines: [{ therapyId: 5, fromDay: 1, toDay: 7, frequency: 'ALTERNATE_DAYS', time: '09:30' }],
    })
    expect(wrapper.find('[data-test="done"]').exists()).toBe(true)
    expect(api.lookup).toHaveBeenCalledTimes(2)
  })

  it.each([
    ['from-day', '0', messages.en.validation.Range],
    ['to-day', '366', messages.en.validation.Range],
    ['to-day', '', messages.en.validation.NotBlank],
    ['time', '', messages.en.validation.NotBlank],
    ['from-day', '9', messages.en.validation.DayOrder],
  ])('refuses a line with %s "%s" before sending it', async (field, text, message) => {
    const { wrapper, api } = await open()
    await fillNew(wrapper)
    await type(field, text)
    await submit('plan-form')
    expect(api.create).not.toHaveBeenCalled()
    expect(body().find('[data-test="line"]').text()).toContain(message)
  })

  it('adds and removes lines, and keeps at least one', async () => {
    const { wrapper } = await open()
    await wrapper.find('[data-test="add"]').trigger('click')
    const remove = () => body().findAll('[data-test="remove-line"]')
    expect(remove()[0]!.attributes('disabled')).toBeDefined()
    await body().find('[data-test="add-line"]').trigger('click')
    expect(remove()).toHaveLength(2)
    await remove()[0]!.trigger('click')
    expect(remove()).toHaveLength(1)
  })

  it('changes a plan at the version it was read, keeping a retired therapy and package', async () => {
    const { wrapper, api } = await open(fakeApi(patient({ therapies: [], packages: [] })))
    expect(wrapper.find('[data-test="no-therapies"]').exists()).toBe(true)
    await wrapper.find('[data-test="change"]').trigger('click')
    await type('to-day', '5')
    await submit('plan-form')
    expect(api.change).toHaveBeenCalledWith(7, 2, {
      startDate: '2027-01-04',
      entitlementId: 9,
      lines: [{ therapyId: 5, fromDay: 1, toDay: 5, frequency: 'DAILY', time: '09:30' }],
    })
  })

  it('says when someone else changed the plan, and shows an error under its field', async () => {
    const change = vi
      .fn()
      .mockRejectedValueOnce(refusal(409))
      .mockRejectedValueOnce(
        refusal(400, [{ field: 'plan.lines[0].therapyId', messageKey: 'validation.Unknown' }]),
      )
    const { wrapper } = await open(fakeApi(patient(), { change }))
    await wrapper.find('[data-test="change"]').trigger('click')
    await submit('plan-form')
    expect(body().find('[data-test="form-error"]').text()).toBe(m.conflict)
    await submit('plan-form')
    expect(body().find('[data-test="line"]').text()).toContain(messages.en.validation.Unknown)
  })

  it('reads the plans again when the window is closed, because an answer may be lost', async () => {
    const { wrapper, api } = await open()
    await wrapper.find('[data-test="add"]').trigger('click')
    wrapper.findComponent({ name: 'PlanFormDialog' }).vm.$emit('close')
    await flushPromises()
    expect(api.lookup).toHaveBeenCalledTimes(2)
  })

  it('keeps the plans on screen when the server does not answer after a window is closed', async () => {
    const lookup = vi
      .fn()
      .mockResolvedValueOnce(patient())
      .mockRejectedValue(new ApiRequestError(0, NETWORK_ERROR))
    const { wrapper } = await open(fakeApi(patient(), { lookup }))
    await wrapper.find('[data-test="add"]').trigger('click')
    wrapper.findComponent({ name: 'PlanFormDialog' }).vm.$emit('close')
    await flushPromises()
    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('Test Patient')
  })

  it('says when no patient has the number', async () => {
    const { wrapper } = await open(
      fakeApi(patient(), { lookup: vi.fn().mockRejectedValue(refusal(404)) }),
    )
    expect(wrapper.find('[data-test="error"]').text()).toBe(m.unknownPatient)
  })

  it('cannot save while offline', async () => {
    const { wrapper, api } = await open()
    await fillNew(wrapper)
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    window.dispatchEvent(new Event('offline'))
    await flushPromises()
    await submit('plan-form')
    expect(api.create).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="offline"]').exists()).toBe(true)
  })

  it('opens for who may enter plans, needs a connection, and is kept from others', async () => {
    const doctor = await mountApp(
      '/treatment-plans',
      testUser({ permissions: ['treatment.plan.manage'] }),
    )
    expect(doctor.router.currentRoute.value.name).toBe('treatment-plans')
    expect(doctor.router.currentRoute.value.meta.needsConnection).toBe(true)
    document.body.innerHTML = ''
    const nurse = await mountApp('/treatment-plans', testUser({ permissions: ['patient.view'] }))
    expect(nurse.router.currentRoute.value.name).toBe('no-access')
    expect(menuLabels()).not.toContain(messages.en.menu.treatmentPlans)
  })
})

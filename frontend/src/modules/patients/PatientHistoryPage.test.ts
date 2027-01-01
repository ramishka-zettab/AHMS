import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'
import { VSelect } from 'vuetify/components'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import type { ReferenceDataApi } from '../reference-data/api'
import type { PatientDetails, PatientsApi } from './api'
import type { HistoryApi, HistoryEvent } from './historyApi'
import PatientHistoryPage from './PatientHistoryPage.vue'

const t = messages.en.history

const patient = {
  id: 7,
  pid: 'PID-T7',
  firstName: 'Ann',
  lastName: 'Sample',
  sexCode: 'F',
  age: 46,
  allergyStatus: 'RECORDED',
  allergies: [
    { substance: 'Yashtimadhu', allergyTypeCode: null, severityCode: null, reaction: 'rash' },
  ],
} as unknown as PatientDetails

const visit: HistoryEvent = {
  type: 'VISIT',
  occurredAt: '2027-01-04T03:30:00Z',
  reference: 'V-1',
  sourceId: 1,
  details: {
    doctorId: '3',
    doctorName: 'Doctor Sample',
    visitType: 'PAYING',
    status: 'COMPLETED',
    source: 'WALK_IN',
  },
}
const allergy: HistoryEvent = {
  type: 'ALLERGY',
  occurredAt: '2027-01-03T03:30:00Z',
  reference: null,
  sourceId: 2,
  details: { substance: 'පොල් තෙල්', reaction: 'rash', state: 'ENTERED_IN_ERROR' },
}

const prescription: HistoryEvent = {
  type: 'PRESCRIPTION',
  occurredAt: '2027-01-02T03:30:00Z',
  reference: 'P-000123',
  sourceId: 3,
  details: {
    doctorName: 'Doctor Sample',
    rxNo: 'RX-000001',
    prescriptionState: 'ENTERED_IN_ERROR',
    errorReason: 'wrong paper',
    medicine1: 'Medicine One',
    dose1: '10 g',
    frequency1: 'TWICE_DAILY',
    days1: '5',
    qty1: '50',
    unit1: 'G',
  },
}

const page = (items: HistoryEvent[], number = 0, totalPages = 1) => ({
  items,
  page: number,
  size: 20,
  totalItems: items.length,
  totalPages,
})

const fakeApi = (history = vi.fn().mockResolvedValue(page([visit, allergy]))) =>
  ({ history }) as HistoryApi & { history: ReturnType<typeof vi.fn> }

const patientsApi = { get: vi.fn().mockResolvedValue(patient) } as unknown as PatientsApi
const referenceApi = {
  getList: vi.fn().mockResolvedValue({ key: 'x', name: 'x', items: [] }),
} as unknown as ReferenceDataApi

async function show(
  api: HistoryApi,
  locale: 'en' | 'si' = 'en',
  records: PatientsApi = patientsApi,
  pinia = createPinia(),
  reference: ReferenceDataApi = referenceApi,
) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { render: () => null } },
      { path: '/patients/:id', name: 'patient-profile', component: { render: () => null } },
    ],
  })
  const wrapper = mount(PatientHistoryPage, {
    props: { id: 7, api, patientsApi: records, referenceApi: reference },
    global: { plugins: [pinia, createAppVuetify(), createAppI18n(locale), router] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

const printed = () => document.body.querySelector('.history-print')?.textContent ?? ''

enableAutoUnmount(afterEach)

describe('patient history', () => {
  beforeEach(() => {
    document.body.innerHTML = ''
    window.print = vi.fn()
  })

  it('shows the allergies on top and the timeline, with nothing to type into', async () => {
    const api = fakeApi()
    const wrapper = await show(api)

    expect(wrapper.get('[data-test="banner"]').text()).toContain('Ann Sample')
    expect(wrapper.get('[data-test="banner"]').text()).toContain('Yashtimadhu: rash')
    const text = wrapper.get('[data-test="timeline"]').text()
    expect(text.indexOf(t.type.VISIT)).toBeLessThan(text.indexOf(t.type.ALLERGY))
    expect(text).toContain('Doctor Sample')
    expect(text).toContain(t.visitStatus.COMPLETED)
    expect(text).toContain('පොල් තෙල්')
    expect(text).toContain(t.allergyState.ENTERED_IN_ERROR)
    expect(wrapper.find('textarea').exists()).toBe(false)
    // The type filter is the only control with an input.
    const inputs = wrapper.findAll('input').filter((i) => !i.element.closest('.v-select'))
    expect(inputs).toHaveLength(0)
    expect(api.history).toHaveBeenCalledWith(7, [], 0, 20)
  })

  it('filters by type from the first page', async () => {
    const api = fakeApi()
    const wrapper = await show(api)

    wrapper.findComponent(VSelect).vm.$emit('update:modelValue', ['VISIT'])
    await flushPromises()

    expect(api.history).toHaveBeenLastCalledWith(7, ['VISIT'], 0, 20)
  })

  it('pages', async () => {
    const api = fakeApi(vi.fn().mockResolvedValue(page([visit], 0, 2)))
    const wrapper = await show(api)

    await wrapper.get('[data-test="history-next"]').trigger('click')
    await flushPromises()

    expect(api.history).toHaveBeenLastCalledWith(7, [], 1, 20)
  })

  it('prints every page of the filtered timeline in the chosen language', async () => {
    const history = vi.fn((_id: number, _types: string[], number: number, size: number) =>
      Promise.resolve(
        size === 100 ? page([number === 0 ? visit : allergy], number, 2) : page([visit], 0, 2),
      ),
    )
    const wrapper = await show(fakeApi(history as never), 'si')

    await wrapper.get('[data-test="print"]').trigger('click')
    await flushPromises()

    expect(history).toHaveBeenCalledWith(7, [], 0, 100)
    expect(history).toHaveBeenCalledWith(7, [], 1, 100)
    expect(window.print).toHaveBeenCalledOnce()
    expect(printed()).toContain('Ann Sample')
    expect(printed()).toContain('Doctor Sample')
    expect(printed()).toContain('පොල් තෙල්')
    expect(printed()).toContain(messages.si.history.type.VISIT)
  })

  it('prints nothing when a page cannot be read', async () => {
    const history = vi.fn((_id: number, _types: string[], _page: number, size: number) =>
      size === 100
        ? Promise.reject(new ApiRequestError(500, UNKNOWN_ERROR))
        : Promise.resolve(page([visit])),
    )
    const wrapper = await show(fakeApi(history as never))

    await wrapper.get('[data-test="print"]').trigger('click')
    await flushPromises()

    expect(window.print).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
  })

  const records = (...answers: (PatientDetails | Error)[]) => {
    const get = vi.fn()
    for (const answer of answers) {
      if (answer instanceof Error) get.mockRejectedValueOnce(answer)
      else get.mockResolvedValueOnce(answer)
    }
    return { get } as unknown as PatientsApi & { get: ReturnType<typeof vi.fn> }
  }
  const changed = {
    ...patient,
    allergies: [{ ...patient.allergies[0]!, substance: 'Penicillin' }],
  }

  it('reads the allergies again with the events, on screen and for printing', async () => {
    const api = records(patient, changed, patient)
    const wrapper = await show(fakeApi(), 'en', api)

    wrapper.findComponent(VSelect).vm.$emit('update:modelValue', ['VISIT'])
    await flushPromises()
    expect(wrapper.get('[data-test="banner"]').text()).toContain('Penicillin')

    await wrapper.get('[data-test="print"]').trigger('click')
    await flushPromises()
    expect(api.get).toHaveBeenCalledTimes(3)
    expect(printed()).toContain('Yashtimadhu')
    expect(printed()).not.toContain('Penicillin')
  })

  it('cannot print while the timeline is still loading', async () => {
    const history = vi
      .fn()
      .mockResolvedValueOnce(page([visit]))
      .mockReturnValue(new Promise(() => {}))
    const wrapper = await show(fakeApi(history))
    wrapper.findComponent(VSelect).vm.$emit('update:modelValue', ['ALLERGY'])
    await flushPromises()

    expect(wrapper.get('[data-test="print"]').attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('does not print once the screen has been left', async () => {
    let answer: (value: unknown) => void = () => {}
    const history = vi
      .fn()
      .mockResolvedValueOnce(page([visit]))
      .mockReturnValue(new Promise((resolve) => (answer = resolve)))
    const wrapper = await show(fakeApi(history))
    await wrapper.get('[data-test="print"]').trigger('click')

    wrapper.unmount()
    answer(page([visit]))
    await flushPromises()

    expect(window.print).not.toHaveBeenCalled()
  })

  it('prints nothing when the patient cannot be read again', async () => {
    const api = records(patient, new ApiRequestError(500, UNKNOWN_ERROR))
    const wrapper = await show(fakeApi(), 'en', api)

    await wrapper.get('[data-test="print"]').trigger('click')
    await flushPromises()

    expect(window.print).not.toHaveBeenCalled()
    expect(printed()).toBe('')
    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
  })

  it('does not print when the session was locked while the pages were being read', async () => {
    const pinia = createPinia()
    const history = vi.fn((_id: number, _types: string[], _page: number, size: number) => {
      if (size === 100) useAuthStore(pinia).locked = true
      return Promise.resolve(page([visit]))
    })
    const wrapper = await show(fakeApi(history as never), 'en', patientsApi, pinia)

    await wrapper.get('[data-test="print"]').trigger('click')
    await flushPromises()

    expect(window.print).not.toHaveBeenCalled()
    expect(printed()).toBe('')
  })

  it('says there are allergies when none is on file, on screen and on paper', async () => {
    const none = { ...patient, allergies: [] }
    const wrapper = await show(fakeApi(), 'en', records(none, none))
    const label = messages.en.patients.allergyNoDetails

    expect(wrapper.get('[data-test="banner"]').text()).toContain(label)
    await wrapper.get('[data-test="print"]').trigger('click')
    await flushPromises()
    expect(printed()).toContain(label)
  })

  it('shows a refusal and no timeline', async () => {
    const wrapper = await show(
      fakeApi(vi.fn().mockRejectedValue(new ApiRequestError(403, UNKNOWN_ERROR))),
    )

    expect(wrapper.get('[data-test="error"]').text()).toContain(messages.en.error.http['403'])
    expect(wrapper.find('[data-test="timeline"]').exists()).toBe(false)
  })

  it('shows a prescription line by line, and that it was entered in error', async () => {
    const wrapper = await show(fakeApi(vi.fn().mockResolvedValue(page([prescription]))))

    const text = wrapper.get('[data-test="timeline"]').text()
    expect(text).toContain(t.type.PRESCRIPTION)
    expect(text).toContain('P-000123')
    expect(text).toContain('RX-000001')
    expect(text).toContain(t.prescriptionState.ENTERED_IN_ERROR)
    expect(text).toContain('wrong paper')
    expect(text).toContain('Medicine One · 10 g · TWICE_DAILY · Days: 5 · Quantity: 50 G')
  })

  it('names the unit by its label, also a retired one', async () => {
    const units = {
      getList: vi.fn((key: string) =>
        Promise.resolve({
          key,
          name: key,
          items:
            key === 'stock_unit'
              ? [{ code: 'G', labels: { en: 'grams', si: '', ta: '' }, active: false }]
              : [],
        }),
      ),
    } as unknown as ReferenceDataApi
    const wrapper = await show(
      fakeApi(vi.fn().mockResolvedValue(page([prescription]))),
      'en',
      patientsApi,
      createPinia(),
      units,
    )

    expect(wrapper.get('[data-test="timeline"]').text()).toContain('Quantity: 50 grams')
  })
})

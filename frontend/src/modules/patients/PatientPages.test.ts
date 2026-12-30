import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'
import { VSelect, VTextField, VTextarea } from 'vuetify/components'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { testUser } from '../../test/mountApp'
import type { ReferenceDataApi } from '../reference-data/api'
import type { AllergyStatus, PatientDetails, PatientsApi } from './api'
import PatientListPage from './PatientListPage.vue'
import PatientProfilePage from './PatientProfilePage.vue'
import { searchTerm } from './searchTerm'

const t = messages.en.patients
const f = messages.en.registration.field

const details = (over: Partial<PatientDetails> = {}): PatientDetails => ({
  id: 7,
  pid: 'PID-T7',
  titleCode: null,
  firstName: 'Ann',
  lastName: 'Sample',
  sexCode: 'F',
  dateOfBirth: '1980-02-03',
  dobEstimated: false,
  age: 46,
  nic: null,
  language: 'EN',
  patientType: 'PAYING',
  status: 'ACTIVE',
  allergyStatus: 'NOT_RECORDED',
  allergies: [],
  mobile: '0700000000',
  email: null,
  address: '1 Sample Road',
  cityCode: null,
  emergencyContact: null,
  privacyNoticeSigned: true,
  version: 3,
  ...over,
})

const row = {
  id: 7,
  pid: 'PID-T7',
  name: 'Ann Sample',
  sexCode: 'F',
  age: 46,
  mobile: '0700000000',
  patientType: 'PAYING',
  status: 'ACTIVE',
}

function fakeApi(over: Partial<Record<keyof PatientsApi, unknown>> = {}) {
  return {
    search: vi
      .fn()
      .mockResolvedValue({ items: [row], page: 0, size: 20, totalItems: 1, totalPages: 1 }),
    get: vi.fn().mockResolvedValue(details()),
    update: vi.fn().mockResolvedValue(details({ mobile: '0711111111', version: 4 })),
    noKnownAllergies: vi.fn().mockResolvedValue(details({ allergyStatus: 'NONE_KNOWN' })),
    recordAllergy: vi.fn().mockResolvedValue(
      details({
        allergyStatus: 'RECORDED',
        allergies: [
          { substance: 'Nuts', allergyTypeCode: null, severityCode: null, reaction: 'Rash' },
        ],
      }),
    ),
    ...over,
  } as unknown as PatientsApi & Record<string, ReturnType<typeof vi.fn>>
}

const referenceApi = {
  getList: vi.fn().mockResolvedValue({ key: 'x', name: 'x', items: [] }),
} as unknown as ReferenceDataApi

const forbidden = new ApiRequestError(403, UNKNOWN_ERROR)

async function mountIn(
  component: object,
  props: object,
  permissions = ['patient.view'],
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
      { path: '/patients/:id', name: 'patient-profile', component: { render: () => null } },
      {
        path: '/patients/:id/history',
        name: 'patient-history',
        component: { render: () => null },
      },
    ],
  })
  const wrapper = mount(component, {
    props,
    global: { plugins: [pinia, router, createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await flushPromises()
  return { wrapper, router }
}

type Wrapper = Awaited<ReturnType<typeof mountIn>>['wrapper']

async function set(wrapper: Wrapper, label: string, value: unknown) {
  // A VSelect holds a VTextField with the same label, so selects are searched first.
  const field = [VSelect, VTextarea, VTextField]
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

enableAutoUnmount(afterEach)
beforeEach(() => {
  searchTerm.value = null
})
afterEach(() => {
  document.body.innerHTML = ''
})

describe('patient list', () => {
  const mountList = (api = fakeApi()) => mountIn(PatientListPage, { api })

  it('lists patients and opens a profile', async () => {
    const { wrapper, router } = await mountList()
    expect(wrapper.text()).toContain('PID-T7')
    await wrapper.get('[data-test="row"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/patients/7')
  })

  it('searches with the text and filters typed', async () => {
    const api = fakeApi()
    const { wrapper } = await mountList(api)
    await set(wrapper, t.search, 'Ann')
    await set(wrapper, f.patientType, 'PAYING')
    await click(wrapper, 'search')
    expect(api.search).toHaveBeenLastCalledWith(
      expect.objectContaining({ q: 'Ann', patientType: 'PAYING', page: 0 }),
    )
  })

  it('takes the header search term, also when already open', async () => {
    searchTerm.value = 'Ann'
    const api = fakeApi()
    await mountList(api)
    expect(api.search).toHaveBeenLastCalledWith(expect.objectContaining({ q: 'Ann' }))
    searchTerm.value = 'Bo'
    await flushPromises()
    expect(api.search).toHaveBeenLastCalledWith(expect.objectContaining({ q: 'Bo' }))
  })

  it('uses the header term once: none is left behind, and the same term searches again', async () => {
    searchTerm.value = 'Ann'
    const api = fakeApi()
    await mountList(api)
    expect(searchTerm.value).toBeNull()
    searchTerm.value = 'Ann'
    await flushPromises()
    expect(api.search).toHaveBeenCalledTimes(2)
  })

  it('pages with the search that was run, not with filters changed since', async () => {
    const search = vi
      .fn()
      .mockResolvedValue({ items: [row], page: 0, size: 20, totalItems: 40, totalPages: 2 })
    const { wrapper } = await mountList(fakeApi({ search }))
    await set(wrapper, t.search, 'Ann')
    await set(wrapper, f.patientType, 'PAYING')
    await click(wrapper, 'next')
    expect(search).toHaveBeenLastCalledWith({ q: '', patientType: null, status: null, page: 1 })
  })

  it('submits from the keyboard through a submit button', async () => {
    const { wrapper } = await mountList()
    expect(wrapper.get('[data-test="search"]').attributes('type')).toBe('submit')
  })

  it('says when the role may not see patient records', async () => {
    const { wrapper } = await mountList(fakeApi({ search: vi.fn().mockRejectedValue(forbidden) }))
    expect(wrapper.get('[data-test="error"]').text()).toContain(t.noAccess)
    expect(wrapper.find('[data-test="row"]').exists()).toBe(false)
  })
})

describe('patient profile', () => {
  const mountProfile = (api = fakeApi(), permissions = ['patient.view', 'patient.create']) =>
    mountIn(PatientProfilePage, { id: 7, api, referenceApi }, permissions)

  // A chip is one fixed-height line unless told otherwise, so long text is cut off on a phone.
  const nuts = { substance: 'Nuts', allergyTypeCode: null, severityCode: null, reaction: 'Rash' }
  it.each([
    ['NOT_RECORDED', []],
    ['NONE_KNOWN', []],
    ['RECORDED', []],
    ['RECORDED', [nuts]],
  ])('lets the banner chips wrap (%s, %o)', async (allergyStatus, allergies) => {
    const patient = details({ allergyStatus: allergyStatus as AllergyStatus, allergies })
    const api = fakeApi({ get: vi.fn().mockResolvedValue(patient) })
    const { wrapper } = await mountProfile(api)
    const chips = wrapper.findAll('.v-chip')
    expect(chips.length).toBeGreaterThan(1)
    for (const chip of chips)
      expect(chip.classes()).toEqual(expect.arrayContaining(['h-auto', 'text-wrap']))
  })

  it('shows the banner with PID, allergy and privacy flags', async () => {
    const { wrapper } = await mountProfile()
    const banner = wrapper.get('[data-test="banner"]').text()
    for (const text of ['Ann Sample', 'PID-T7', '46', t.allergyNotRecorded, t.privacySigned]) {
      expect(banner).toContain(text)
    }
  })

  it('links to the clinical history only with consultation.view', async () => {
    const props = () => ({ id: 7, api: fakeApi(), referenceApi })
    const link = async (permissions: string[], limited: string[] = []) =>
      (await mountIn(PatientProfilePage, props(), permissions, limited)).wrapper

    const reader = await link(['patient.view', 'consultation.view'])
    expect(reader.get('[data-test="history"]').attributes('href')).toBe('/patients/7/history')
    reader.unmount()
    expect((await link(['patient.view'])).find('[data-test="history"]').exists()).toBe(false)
    // A nurse's limited grant is refused by the history API.
    const nurse = await link(['patient.view', 'consultation.view'], ['consultation.view'])
    expect(nurse.find('[data-test="history"]').exists()).toBe(false)
  })

  it('offers no changes without patient.create', async () => {
    const { wrapper } = await mountProfile(fakeApi(), ['patient.view'])
    for (const name of ['edit', 'none-known', 'add-allergy']) {
      expect(wrapper.find(`[data-test="${name}"]`).exists()).toBe(false)
    }
  })

  it('saves edited details with the version it read', async () => {
    const api = fakeApi()
    const { wrapper } = await mountProfile(api)
    await click(wrapper, 'edit')
    await set(wrapper, f.mobile, '0711111111')
    await click(wrapper, 'save')
    expect(api.update).toHaveBeenCalledWith(
      7,
      expect.objectContaining({ version: 3, mobile: '0711111111', emergencyContact: null }),
    )
    expect(wrapper.text()).toContain('0711111111')
    expect(wrapper.find('[data-test="save"]').exists()).toBe(false)
  })

  it('reloads and says so when someone else saved first', async () => {
    const update = vi.fn().mockRejectedValue(new ApiRequestError(409, UNKNOWN_ERROR))
    const api = fakeApi({ update })
    const { wrapper } = await mountProfile(api)
    await click(wrapper, 'edit')
    await click(wrapper, 'save')
    expect(wrapper.get('[data-test="error"]').text()).toContain(t.conflict)
    expect(api.get).toHaveBeenCalledTimes(2)
  })

  it('records no known allergies, or an allergy', async () => {
    const api = fakeApi()
    const { wrapper } = await mountProfile(api)
    await click(wrapper, 'none-known')
    expect(api.noKnownAllergies).toHaveBeenCalledWith(7)
    expect(wrapper.get('[data-test="banner"]').text()).toContain(t.allergyNone)
    await click(wrapper, 'add-allergy')
    await set(wrapper, f.substance, 'Nuts')
    await set(wrapper, f.reaction, 'Rash')
    await click(wrapper, 'save-allergy')
    expect(api.recordAllergy).toHaveBeenCalledWith(
      7,
      expect.objectContaining({ substance: 'Nuts', reaction: 'Rash' }),
    )
    expect(wrapper.get('[data-test="banner"]').text()).toContain('Nuts')
    expect(wrapper.find('[data-test="none-known"]').exists()).toBe(false)
  })

  it('shows no record data when the role may not see it', async () => {
    const { wrapper } = await mountProfile(fakeApi({ get: vi.fn().mockRejectedValue(forbidden) }))
    expect(wrapper.get('[data-test="error"]').text()).toContain(t.noAccess)
    expect(wrapper.find('[data-test="banner"]').exists()).toBe(false)
  })
})

describe('documents on the profile (AHMS-63)', () => {
  const api = () =>
    fakeApi({
      documents: vi.fn().mockResolvedValue({
        maxSizeMb: 10,
        documents: { items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 },
      }),
    })

  it('shows the card only with the view permission', async () => {
    const nurse = api()
    const without = await mountIn(PatientProfilePage, { id: 7, api: nurse, referenceApi })
    expect(without.wrapper.find('[data-test="documents"]').exists()).toBe(false)
    expect(nurse.documents).not.toHaveBeenCalled()

    const clerk = api()
    const withIt = await mountIn(PatientProfilePage, { id: 7, api: clerk, referenceApi }, [
      'patient.view',
      'patient.document.view',
    ])
    expect(withIt.wrapper.find('[data-test="documents"]').exists()).toBe(true)
    expect(clerk.documents).toHaveBeenCalledWith(7, 0)
  })
})

import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import type { RolesApi } from './api'
import RolesPage from './RolesPage.vue'
import type { Role } from './types'

const role = (overrides: Partial<Role> = {}): Role => ({
  id: 1,
  code: 'PHARMACIST',
  name: 'Pharmacist',
  canSee: 'Counter stock',
  cannotSee: 'Consultation notes',
  lockVersion: 3,
  grants: { 'pharmacy.dispense': 'FULL', 'patient.view': 'LIMITED' },
  stores: { S1: 'NONE', S2: 'NONE' },
  ...overrides,
})

const permissions = [
  { key: 'patient.view', description: "See a patient's record", area: 'patient', limitable: true },
  {
    key: 'pharmacy.dispense',
    description: 'Dispense medicine',
    area: 'pharmacy',
    limitable: true,
  },
]

const user = {
  userId: 7,
  username: 'sample.user',
  displayName: 'Sample User',
  roles: ['Pharmacist'],
  own: { S1: 'NONE' as const, S2: 'NONE' as const },
  fromRoles: { S1: 'VIEW' as const, S2: 'NONE' as const },
}

function fakeApi(overrides: Partial<RolesApi> = {}) {
  return {
    list: vi.fn().mockResolvedValue([role()]),
    permissions: vi.fn().mockResolvedValue(permissions),
    create: vi.fn().mockResolvedValue(role({ id: 2, name: 'Senior pharmacist' })),
    update: vi.fn().mockResolvedValue(role({ lockVersion: 4 })),
    userScopes: vi.fn().mockResolvedValue({ items: [user], page: 0, totalPages: 1 }),
    saveUserScope: vi.fn().mockResolvedValue({ ...user, own: { S1: 'FULL', S2: 'NONE' } }),
    ...overrides,
  } as unknown as RolesApi
}

async function mountPage(api: RolesApi, granted = ['role.manage', 'user.scope.assign']) {
  const pinia = createPinia()
  useAuthStore(pinia).permissions = granted
  const wrapper = mount(RolesPage, {
    props: { api },
    global: { plugins: [pinia, createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

type Page = Awaited<ReturnType<typeof mountPage>>
const set = (wrapper: Page, testId: string, value: string) =>
  wrapper.find(`[data-test="${testId}"]`).setValue(value)
const save = async (wrapper: Page) => {
  await wrapper.find('[data-test="role-form"]').trigger('submit')
  await flushPromises()
}

afterEach(() => {
  vi.restoreAllMocks()
  document.body.innerHTML = ''
})

describe('roles page', () => {
  it('offers Limited only where it narrows something, or where the role already has it', async () => {
    const full = {
      key: 'patient.create',
      description: 'Register',
      area: 'patient',
      limitable: false,
    }
    const api = fakeApi({ permissions: vi.fn().mockResolvedValue([...permissions, full]) })
    const wrapper = await mountPage(api)
    await wrapper.find('[data-test="new-role"]').trigger('click')
    const options = (key: string) =>
      wrapper.findAll(`[data-test="grant-${key}"] option`).map((o) => o.attributes('value'))
    expect(options('patient.view')).toEqual(['', 'LIMITED', 'FULL'])
    expect(options('patient.create')).toEqual(['', 'FULL'])

    // A role saved before the rule still shows what it holds.
    api.list = vi.fn().mockResolvedValue([role({ grants: { 'patient.create': 'LIMITED' } })])
    const old = await mountPage(api)
    await old.find('[data-test="role-1"]').trigger('click')
    expect(
      old.findAll('[data-test="grant-patient.create"] option').map((o) => o.attributes('value')),
    ).toEqual(['', 'LIMITED', 'FULL'])
  })

  it('creates a role with the chosen permissions and store access', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await wrapper.find('[data-test="new-role"]').trigger('click')
    await wrapper.find('[data-test="role-name"] input').setValue('Senior pharmacist')
    await set(wrapper, 'grant-pharmacy.dispense', 'FULL')
    await set(wrapper, 'store-S1', 'VIEW')
    await save(wrapper)
    expect(api.create).toHaveBeenCalledWith({
      name: 'Senior pharmacist',
      grants: { 'pharmacy.dispense': 'FULL' },
      stores: { S1: 'VIEW', S2: 'NONE' },
      lockVersion: 0,
    })
    expect(wrapper.find('[data-test="saved"]').exists()).toBe(true)
  })

  it('saves an edited role with the version it read, leaving out removed permissions', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await wrapper.find('[data-test="role-1"]').trigger('click')
    await set(wrapper, 'grant-patient.view', '')
    await save(wrapper)
    expect(api.update).toHaveBeenCalledWith(1, {
      name: 'Pharmacist',
      grants: { 'pharmacy.dispense': 'FULL' },
      stores: { S1: 'NONE', S2: 'NONE' },
      lockVersion: 3,
    })
  })

  it('shows why the server refused a role', async () => {
    const refusal = new ApiRequestError(400, {
      ...UNKNOWN_ERROR,
      fieldErrors: [{ field: 'grants', messageKey: 'validation.AdminMustKeep' }],
    })
    const wrapper = await mountPage(fakeApi({ update: vi.fn().mockRejectedValue(refusal) }))
    await wrapper.find('[data-test="role-1"]').trigger('click')
    await save(wrapper)
    expect(wrapper.find('[data-test="error"]').text()).toContain(
      messages.en.validation.AdminMustKeep,
    )
  })

  it('shows the data scope of each role', async () => {
    const wrapper = await mountPage(fakeApi())
    const table = wrapper.find('[data-test="data-scope"]').text()
    expect(table).toContain('Counter stock')
    expect(table).toContain('Consultation notes')
  })

  it('saves a user store level as soon as it is changed', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await set(wrapper, 'scope-7-S1', 'FULL')
    await flushPromises()
    expect(api.saveUserScope).toHaveBeenCalledWith(7, { S1: 'FULL' })
  })

  it('takes no second store change for a user while one is being saved', async () => {
    const api = fakeApi({ saveUserScope: vi.fn().mockReturnValue(new Promise(() => {})) })
    const wrapper = await mountPage(api)
    await set(wrapper, 'scope-7-S1', 'FULL')
    for (const store of ['S1', 'S2'])
      expect(wrapper.find(`[data-test="scope-7-${store}"]`).attributes('disabled')).toBeDefined()
  })

  it('keeps the form on the role being saved until the server answers', async () => {
    const api = fakeApi({ update: vi.fn().mockReturnValue(new Promise(() => {})) })
    const wrapper = await mountPage(api)
    await wrapper.find('[data-test="role-1"]').trigger('click')
    await save(wrapper)
    for (const button of ['role-1', 'new-role'])
      expect(wrapper.find(`[data-test="${button}"]`).attributes('disabled')).toBeDefined()
  })

  it('hides the store scope per user without the permission to assign it', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api, ['role.manage'])
    expect(wrapper.find('[data-test="user-scope"]').exists()).toBe(false)
    expect(api.userScopes).not.toHaveBeenCalled()
  })

  it('cannot save while offline', async () => {
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await wrapper.find('[data-test="role-1"]').trigger('click')
    expect(wrapper.find('[data-test="offline"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="save-role"]').attributes('disabled')).toBeDefined()
    expect(wrapper.find('[data-test="scope-7-S1"]').attributes('disabled')).toBeDefined()
    await save(wrapper)
    expect(api.update).not.toHaveBeenCalled()
  })
})

import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import type { ReferenceDataApi } from '../reference-data/api'
import type { UsersApi } from './api'
import type { User } from './types'
import UsersPage from './UsersPage.vue'

const nurse = { id: 3, code: 'NURSE', name: 'Nurse' }
const adminRole = { id: 1, code: 'ADMIN', name: 'Administrator' }

const user = (overrides: Partial<User> = {}): User => ({
  id: 7,
  displayName: 'Sample Nurse',
  username: 'sample.nurse@hospital.test',
  email: 'sample.nurse@hospital.test',
  status: 'ACTIVE',
  mfaEnabled: false,
  lastSignInAt: null,
  disabledReason: null,
  roles: [nurse],
  ...overrides,
})

const link = { token: 'one-time-token', expiresAt: '2026-12-29T05:00:00Z' }

function fakeApi(overrides: Partial<UsersApi> = {}, list: User[] = [user()]) {
  return {
    list: vi.fn().mockResolvedValue({ items: list, page: 0, totalPages: 1 }),
    summary: vi
      .fn()
      .mockResolvedValue({ active: 4, total: 6, disabled: 2, admins: 1, twoStepPercent: 25 }),
    roles: vi.fn().mockResolvedValue([
      { ...adminRole, restricted: true },
      { ...nurse, restricted: false },
    ]),
    add: vi.fn().mockResolvedValue({ user: user({ status: 'INVITED' }), link }),
    changeRoles: vi.fn().mockResolvedValue(user()),
    disable: vi.fn().mockResolvedValue(user({ status: 'DISABLED' })),
    enable: vi.fn().mockResolvedValue({ user: user({ status: 'INVITED' }), link }),
    resetPassword: vi.fn().mockResolvedValue(link),
    ...overrides,
  } as unknown as UsersApi
}

const refApi = {
  getList: vi.fn().mockResolvedValue({
    key: 'user_disable_reason',
    name: 'User disable reasons',
    items: [
      {
        code: 'LONG_LEAVE',
        labels: { en: 'Long leave', si: null, ta: null },
        sortOrder: 20,
        active: true,
      },
    ],
  }),
} as unknown as ReferenceDataApi

async function mountPage(
  api: UsersApi,
  granted = ['user.manage', 'user.scope.assign', 'role.manage'],
) {
  const pinia = createPinia()
  const auth = useAuthStore(pinia)
  auth.permissions = granted
  auth.user = { id: '99' } as typeof auth.user
  const wrapper = mount(UsersPage, {
    props: { api, refApi },
    global: { plugins: [pinia, createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

type Page = Awaited<ReturnType<typeof mountPage>>
const find = (wrapper: Page, testId: string) => wrapper.find(`[data-test="${testId}"]`)
const click = (wrapper: Page, testId: string) => find(wrapper, testId).trigger('click')
const submit = async (wrapper: Page) => {
  await find(wrapper, 'action-form').trigger('submit')
  await flushPromises()
}

afterEach(() => {
  vi.restoreAllMocks()
  document.body.innerHTML = ''
})

describe('users page', () => {
  it('shows the counts and the users', async () => {
    const wrapper = await mountPage(fakeApi())
    expect(find(wrapper, 'kpi-active').text()).toContain('4 / 6')
    expect(find(wrapper, 'kpi-twoStep').text()).toContain('25%')
    expect(find(wrapper, 'kpi-disabled').text()).toContain('2')
    expect(find(wrapper, 'kpi-admins').text()).toContain('1')
    expect(find(wrapper, 'user-7').text()).toContain('sample.nurse@hospital.test')
  })

  it('filters by role and status from the first page', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await find(wrapper, 'filter-role').setValue('3')
    await find(wrapper, 'filter-status').setValue('DISABLED')
    await flushPromises()
    expect(api.list).toHaveBeenLastCalledWith({ role: 3, status: 'DISABLED', page: 0 })
  })

  it('adds a user and shows the one-time link to hand over', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await click(wrapper, 'add')
    await find(wrapper, 'name').setValue('New Person')
    await find(wrapper, 'email').setValue('new.person@hospital.test')
    await find(wrapper, 'give-3').setValue(true)
    await submit(wrapper)
    expect(api.add).toHaveBeenCalledWith('New Person', 'new.person@hospital.test', [3])
    const url = find(wrapper, 'link-url').element as HTMLInputElement
    expect(url.value).toBe(`${window.location.origin}/reset-password#token=one-time-token`)
  })

  it('forgets the link when the next action starts', async () => {
    const wrapper = await mountPage(fakeApi())
    await click(wrapper, 'reset-7')
    await submit(wrapper)
    expect(find(wrapper, 'link').exists()).toBe(true)
    await click(wrapper, 'roles-7')
    expect(find(wrapper, 'link').exists()).toBe(false)
  })

  it('changes roles with a reason', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await click(wrapper, 'roles-7')
    await find(wrapper, 'give-1').setValue(true)
    await find(wrapper, 'reason').setValue('Now in charge')
    await submit(wrapper)
    expect(api.changeRoles).toHaveBeenCalledWith(7, [3, 1], 'Now in charge')
  })

  it('disables with a reason from the list', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await click(wrapper, 'disable-7')
    await find(wrapper, 'disable-reason').setValue('LONG_LEAVE')
    await submit(wrapper)
    expect(api.disable).toHaveBeenCalledWith(7, 'LONG_LEAVE')
  })

  it('enables a disabled user, showing why they were disabled', async () => {
    const api = fakeApi({}, [user({ status: 'DISABLED', disabledReason: 'LONG_LEAVE' })])
    const wrapper = await mountPage(api)
    expect(find(wrapper, 'user-7').text()).toContain('Long leave')
    await click(wrapper, 'enable-7')
    await submit(wrapper)
    expect(api.enable).toHaveBeenCalledWith(7)
    expect(find(wrapper, 'link').exists()).toBe(true)
  })

  it('shows why the server refused', async () => {
    const refusal = new ApiRequestError(400, {
      ...UNKNOWN_ERROR,
      fieldErrors: [{ field: 'user', messageKey: 'validation.LastAdmin' }],
    })
    const wrapper = await mountPage(fakeApi({ disable: vi.fn().mockRejectedValue(refusal) }))
    await click(wrapper, 'disable-7')
    await submit(wrapper)
    expect(find(wrapper, 'error').text()).toContain(messages.en.validation.LastAdmin)
  })

  it('does not offer to disable yourself', async () => {
    const wrapper = await mountPage(fakeApi({}, [user({ id: 99 })]))
    expect(find(wrapper, 'disable-99').exists()).toBe(false)
    expect(find(wrapper, 'roles-99').exists()).toBe(true)
  })

  it('leaves role managers alone without role.manage', async () => {
    const api = fakeApi({}, [user({ roles: [adminRole] })])
    const wrapper = await mountPage(api, ['user.manage', 'user.scope.assign'])
    for (const action of ['roles-7', 'reset-7', 'disable-7'])
      expect(find(wrapper, action).exists()).toBe(false)
    await click(wrapper, 'add')
    expect(find(wrapper, 'give-1').attributes('disabled')).toBeDefined()
    expect(find(wrapper, 'give-3').attributes('disabled')).toBeUndefined()
  })

  it('offers no role choice without the permission to assign roles', async () => {
    const wrapper = await mountPage(fakeApi(), ['user.manage'])
    expect(find(wrapper, 'add').exists()).toBe(false)
    expect(find(wrapper, 'roles-7').exists()).toBe(false)
    expect(find(wrapper, 'disable-7').exists()).toBe(true)
  })

  it('cannot change anything while offline', async () => {
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const wrapper = await mountPage(fakeApi())
    expect(find(wrapper, 'offline').exists()).toBe(true)
    for (const button of ['add', 'roles-7', 'reset-7', 'disable-7'])
      expect(find(wrapper, button).attributes('disabled')).toBeDefined()
  })
})

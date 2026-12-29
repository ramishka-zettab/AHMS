import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { RouteLocationNormalized } from 'vue-router'
import * as authApi from './authApi'
import { useAuthStore } from './authStore'
import { permissionGuard } from './permissionGuard'

vi.mock('./authApi')

const route = (permission?: string, extra: Partial<RouteLocationNormalized> = {}) =>
  ({ meta: { permission }, fullPath: '/somewhere', ...extra }) as RouteLocationNormalized

describe('permission guard', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    sessionStorage.clear()
    setActivePinia(createPinia())
  })

  const signIn = (permissions: string[]) => {
    const auth = useAuthStore()
    auth.accessToken = 'token'
    auth.permissions = permissions
  }

  it('lets anyone open a public route such as the sign-in page', async () => {
    expect(await permissionGuard({ meta: { public: true } } as RouteLocationNormalized)).toBe(true)
  })

  it('lets a signed-in user open a route that needs no permission', async () => {
    signIn([])
    expect(await permissionGuard(route())).toBe(true)
  })

  it('lets a user with the permission key in', async () => {
    signIn(['patient.view'])
    expect(await permissionGuard(route('patient.view'))).toBe(true)
  })

  it('sends a user without the key to the no-access page', async () => {
    signIn(['patient.create'])
    expect(await permissionGuard(route('patient.view'))).toEqual({ name: 'no-access' })
  })

  it('sends someone who is not signed in to the sign-in page, remembering where they wanted to go', async () => {
    expect(await permissionGuard(route('patient.view'))).toEqual({
      name: 'login',
      query: { redirect: '/somewhere' },
    })
  })

  it('does not remember the home page as a redirect', async () => {
    expect(await permissionGuard(route(undefined, { fullPath: '/' }))).toEqual({
      name: 'login',
      query: {},
    })
  })

  it('restores a saved session before deciding', async () => {
    sessionStorage.setItem('ahms.refreshToken', 'saved')
    vi.mocked(authApi.refresh).mockResolvedValue({
      accessToken: 'a',
      refreshToken: 'saved-2',
      user: { id: '1', username: 'u', displayName: 'U', roles: [], permissions: ['patient.view'] },
    })
    expect(await permissionGuard(route('patient.view'))).toBe(true)
  })

  it('tells the restore when the page being loaded is the waiting-room screen', async () => {
    const restore = vi.spyOn(useAuthStore(), 'restore').mockResolvedValue(false)
    await permissionGuard(route('appointment.manage', { name: 'queue-display' }))
    await permissionGuard(route('appointment.manage', { name: 'queue' }))
    expect(restore.mock.calls).toEqual([[true], [false]])
  })
})

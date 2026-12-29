import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { resetOfflineStore } from '../../test/offline'
import { saveDevice } from '../offline/device'
import { closeVault, needsPreviousPassword, openUserId, openVault } from '../offline/vault'
import { ApiRequestError, UNKNOWN_ERROR } from '../http/apiError'
import * as authApi from './authApi'
import { useAuthStore } from './authStore'

vi.mock('./authApi')

const session = (id = 'u1') => ({
  accessToken: `access-${id}`,
  refreshToken: `refresh-${id}`,
  user: { id, username: `user-${id}`, displayName: id, roles: [], permissions: [] },
})
const register = () =>
  saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
const reload = () => {
  closeVault() // memory is gone
  setActivePinia(createPinia())
  return useAuthStore()
}

describe('auth store with the local store', () => {
  beforeEach(async () => {
    vi.resetAllMocks()
    sessionStorage.clear()
    closeVault()
    await resetOfflineStore()
    setActivePinia(createPinia())
    vi.mocked(authApi.login).mockResolvedValue(session())
    vi.mocked(authApi.refresh).mockResolvedValue(session())
  })

  async function signedIn() {
    const auth = useAuthStore()
    await auth.login('user-u1', 'pw')
    return auth
  }

  it('leaves everything as it was on a computer that is not set up', async () => {
    const auth = await signedIn()
    expect(openUserId.value).toBeNull()
    const after = reload()
    await after.restore()
    expect(auth.isSignedIn).toBe(true)
    expect(after.locked).toBe(false)
  })

  it('opens the store at an online sign-in and closes it at lock and sign-out', async () => {
    await register()
    const auth = await signedIn()
    expect(openUserId.value).toBe('u1')
    auth.lock()
    expect(openUserId.value).toBeNull()
    await auth.unlock('pw')
    expect(openUserId.value).toBe('u1')
    await auth.logout()
    expect(openUserId.value).toBeNull()
  })

  it('does not open the store when the server refuses the password', async () => {
    await register()
    await signedIn()
    useAuthStore().lock()
    vi.mocked(authApi.login).mockRejectedValue(new ApiRequestError(401, UNKNOWN_ERROR))
    await expect(useAuthStore().unlock('pw')).rejects.toThrow()
    expect(openUserId.value).toBeNull()
  })

  it('closes the store when the session is refused', async () => {
    await register()
    const auth = await signedIn()
    vi.mocked(authApi.refresh).mockRejectedValue(new ApiRequestError(401, UNKNOWN_ERROR))
    await auth.refresh()
    expect(openUserId.value).toBeNull()
  })

  it('comes back locked after a reload on a registered computer', async () => {
    await register()
    await signedIn()
    const auth = reload()
    expect(await auth.restore()).toBe(true)
    expect(auth.locked).toBe(true)
    expect(openUserId.value).toBeNull()
    expect(sessionStorage.getItem('ahms.locked')).toBe('1')
  })

  it('locks on the server too after a reload on a registered computer', async () => {
    await register()
    await signedIn()
    const auth = reload()
    await auth.restore()
    expect(authApi.lock).toHaveBeenCalledWith('refresh-u1', false)
  })

  it('keeps the waiting-room screen readable when it is loaded on a registered computer', async () => {
    await register()
    await signedIn()
    const auth = reload()
    await auth.restore(true)
    expect(auth.locked).toBe(true)
    expect(authApi.lock).toHaveBeenCalledTimes(1)
    expect(authApi.lock).toHaveBeenCalledWith('refresh-u1', true)
  })

  it('asks for the previous password when it was changed elsewhere', async () => {
    await register()
    await openVault({ id: 'u1', username: 'user-u1' }, 'old')
    await signedIn()
    expect(needsPreviousPassword.value).toBe(true)
    expect(useAuthStore().isSignedIn).toBe(true)
  })

  it('signs in even when the local store fails', async () => {
    await register()
    vi.spyOn(crypto.subtle, 'deriveKey').mockRejectedValueOnce(new Error('broken'))
    const auth = await signedIn()
    expect(auth.isSignedIn).toBe(true)
    expect(openUserId.value).toBeNull()
    vi.restoreAllMocks()
  })

  it('leaves the store closed when the screen is locked while it is opening', async () => {
    await register()
    const auth = useAuthStore()
    const signing = auth.login('user-u1', 'pw')
    await vi.waitFor(() => expect(auth.isSignedIn).toBe(true))
    auth.lock()
    await signing
    expect(openUserId.value).toBeNull()
  })

  it('closes the previous user’s store when another user signs in', async () => {
    await register()
    await signedIn()
    vi.mocked(authApi.login).mockResolvedValue(session('u2'))
    await useAuthStore().login('user-u2', 'pw2')
    expect(openUserId.value).toBe('u2')
  })
})

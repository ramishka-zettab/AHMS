import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { resetOfflineStore } from '../../test/offline'
import { ApiRequestError, NETWORK_ERROR, UNKNOWN_ERROR } from '../http/apiError'
import { saveDevice } from '../offline/device'
import { sessionUserId } from '../offline/uploadApi'
import { closeVault, openUserId } from '../offline/vault'
import * as authApi from './authApi'
import { useAuthStore } from './authStore'

vi.mock('./authApi')

const session = (id = 'u1', permissions = ['patient.view']) => ({
  accessToken: `access-${id}`,
  refreshToken: `refresh-${id}`,
  user: {
    id,
    username: `user-${id}`,
    displayName: `Name ${id}`,
    roles: [],
    permissions,
    idleTimeoutSeconds: 600,
  },
})
const noAnswer = () => new ApiRequestError(0, NETWORK_ERROR)
const status = (code: number) => new ApiRequestError(code, UNKNOWN_ERROR)
const register = () =>
  saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')

/** A new page in the same tab. */
const reload = () => {
  closeVault()
  setActivePinia(createPinia())
  return useAuthStore()
}

describe('signing in without the server', () => {
  beforeEach(async () => {
    vi.resetAllMocks()
    sessionStorage.clear()
    closeVault()
    await resetOfflineStore()
    setActivePinia(createPinia())
    vi.mocked(authApi.login).mockResolvedValue(session())
    vi.mocked(authApi.refresh).mockResolvedValue(session())
    vi.mocked(authApi.logout).mockResolvedValue(undefined)
    vi.mocked(authApi.lock).mockResolvedValue(undefined)
  })

  /** u1 signed in online on a set-up computer, then signed out, and the server is gone. */
  async function signedInBefore() {
    await register()
    const auth = useAuthStore()
    await auth.login('user-u1', 'pw')
    await auth.logout()
    vi.mocked(authApi.login).mockRejectedValue(noAnswer())
    vi.mocked(authApi.logout).mockClear()
    return auth
  }

  it.each([0, 500, 502, 503])(
    'signs in from the vault when the server answers %s',
    async (code) => {
      const auth = await signedInBefore()
      vi.mocked(authApi.login).mockRejectedValue(status(code))

      await auth.login('user-u1', 'pw')

      expect(auth.isSignedIn).toBe(true)
      expect(auth.offline).toBe(true)
      expect(auth.locked).toBe(false)
      expect(auth.user?.displayName).toBe('Name u1')
      expect(auth.user?.idleTimeoutSeconds).toBe(600)
      expect(auth.has('patient.view')).toBe(true)
      expect(auth.has('user.manage')).toBe(false)
      expect(openUserId.value).toBe('u1')
    },
  )

  it.each([400, 401, 403, 404, 429])('never falls back after a %s', async (code) => {
    const auth = await signedInBefore()
    vi.mocked(authApi.login).mockRejectedValue(status(code))

    await expect(auth.login('user-u1', 'pw')).rejects.toMatchObject({ status: code })

    expect(auth.isSignedIn).toBe(false)
    expect(openUserId.value).toBeNull()
  })

  it('has no server session: no tokens, and nothing is uploaded', async () => {
    const auth = await signedInBefore()
    await auth.login('user-u1', 'pw')

    expect(auth.accessToken).toBeNull()
    expect(auth.refreshToken).toBeNull()
    expect(sessionStorage.getItem('ahms.refreshToken')).toBeNull()
    expect(sessionUserId()).toBeNull()
    expect(await auth.refresh()).toBeNull()
    expect(authApi.refresh).not.toHaveBeenCalled()
  })

  it('refuses a wrong password with its own message', async () => {
    const auth = await signedInBefore()

    await expect(auth.login('user-u1', 'nope')).rejects.toMatchObject({
      apiError: { messageKey: 'auth.error.offlinePassword' },
    })
    expect(auth.isSignedIn).toBe(false)
    expect(openUserId.value).toBeNull()
  })

  it('refuses a user who never signed in on this computer, saying why', async () => {
    const auth = await signedInBefore()

    await expect(auth.login('user-u9', 'pw')).rejects.toMatchObject({
      apiError: { messageKey: 'auth.error.offlineUnknownUser' },
    })
    expect(auth.isSignedIn).toBe(false)
  })

  it('leaves the answer as it was on a computer that is not set up', async () => {
    vi.mocked(authApi.login).mockRejectedValue(noAnswer())
    await expect(useAuthStore().login('user-u1', 'pw')).rejects.toMatchObject({
      apiError: { code: 'NETWORK_ERROR' },
    })
  })

  it('signs out without the server', async () => {
    const auth = await signedInBefore()
    await auth.login('user-u1', 'pw')

    await auth.logout()

    expect(auth.isSignedIn).toBe(false)
    expect(auth.offline).toBe(false)
    expect(openUserId.value).toBeNull()
    expect(authApi.logout).not.toHaveBeenCalled()
  })

  it('locks and unlocks through the vault', async () => {
    const auth = await signedInBefore()
    await auth.login('user-u1', 'pw')
    auth.lock()
    expect(auth.locked).toBe(true)
    expect(openUserId.value).toBeNull()

    await expect(auth.unlock('nope')).rejects.toBeInstanceOf(ApiRequestError)
    expect(auth.locked).toBe(true)

    await auth.unlock('pw')
    expect(auth.locked).toBe(false)
    expect(openUserId.value).toBe('u1')
    expect(authApi.lock).not.toHaveBeenCalled()
  })

  it('unlocks a server session offline and lets go of its tokens', async () => {
    await register()
    const auth = useAuthStore()
    await auth.login('user-u1', 'pw')
    auth.lock()
    vi.mocked(authApi.login).mockRejectedValue(noAnswer())

    await auth.unlock('pw')

    expect(auth.offline).toBe(true)
    expect(auth.locked).toBe(false)
    expect(auth.accessToken).toBeNull()
    expect(auth.refreshToken).toBeNull()
    expect(sessionStorage.getItem('ahms.refreshToken')).toBeNull()
    expect(sessionStorage.getItem('ahms.locked')).toBeNull()
    // Ended, not just forgotten, in case the server can hear it.
    expect(authApi.logout).toHaveBeenCalledExactlyOnceWith('refresh-u1')
  })

  it('stays locked when the server refuses the unlock', async () => {
    await register()
    const auth = useAuthStore()
    await auth.login('user-u1', 'pw')
    auth.lock()
    vi.mocked(authApi.login).mockRejectedValue(status(401))

    await expect(auth.unlock('pw')).rejects.toMatchObject({ status: 401 })

    expect(auth.locked).toBe(true)
    expect(auth.offline).toBe(false)
    expect(auth.refreshToken).toBe('refresh-u1')
  })

  it('signs in offline after a reload that got no answer', async () => {
    await register()
    await useAuthStore().login('user-u1', 'pw')
    vi.mocked(authApi.login).mockRejectedValue(noAnswer())
    vi.mocked(authApi.refresh).mockRejectedValue(noAnswer())
    const auth = reload()

    expect(await auth.restore()).toBe(false)
    await auth.login('user-u1', 'pw')

    expect(auth.offline).toBe(true)
    expect(sessionStorage.getItem('ahms.refreshToken')).toBeNull()
  })

  it('caches the permissions of the latest renewal', async () => {
    await register()
    const auth = useAuthStore()
    await auth.login('user-u1', 'pw')
    vi.mocked(authApi.refresh).mockResolvedValue(session('u1', ['visit.view']))
    await auth.refresh()
    await vi.waitFor(async () => {
      await auth.logout()
      vi.mocked(authApi.login).mockRejectedValueOnce(noAnswer())
      await auth.login('user-u1', 'pw')
      expect(auth.permissions).toEqual(['visit.view'])
    })
  })

  it('returns to a server session at the next sign-in that gets an answer', async () => {
    const auth = await signedInBefore()
    await auth.login('user-u1', 'pw')
    auth.lock()
    vi.mocked(authApi.login).mockResolvedValue(session())

    await auth.unlock('pw')

    expect(auth.offline).toBe(false)
    expect(sessionUserId()).toBe('u1')
    expect(openUserId.value).toBe('u1')
  })

  it('stays signed out when the user signs out while the vault is opening', async () => {
    const auth = await signedInBefore()
    let fail!: (error: unknown) => void
    vi.mocked(authApi.login).mockReturnValue(new Promise((_, reject) => (fail = reject)))
    const signing = auth.login('user-u1', 'pw')
    await auth.logout()
    fail(noAnswer())

    await signing

    expect(auth.isSignedIn).toBe(false)
    expect(openUserId.value).toBeNull()
  })
})

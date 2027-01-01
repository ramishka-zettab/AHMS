import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiRequestError, NETWORK_ERROR } from '../http/apiError'
import * as authApi from './authApi'
import { useAuthStore } from './authStore'
import type { SessionResponse } from './session'

vi.mock('./authApi')

const session = (overrides: Partial<SessionResponse> = {}): SessionResponse => ({
  accessToken: 'access-1',
  refreshToken: 'refresh-1',
  user: {
    id: 'u1',
    username: 'dr.perera',
    displayName: 'Dr Perera',
    roles: [{ code: 'DOCTOR', name: 'Doctor' }],
    permissions: ['patient.view', 'bed.allocate'],
  },
  ...overrides,
})

const refused = (status: number) =>
  new ApiRequestError(status, {
    code: 'UNAUTHORIZED',
    messageKey: 'error.http.401',
    fieldErrors: [],
    traceId: '',
  })

describe('auth store', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    sessionStorage.clear()
    setActivePinia(createPinia())
  })

  it('starts signed out with no permissions', () => {
    const auth = useAuthStore()
    expect(auth.isSignedIn).toBe(false)
    expect(auth.has('patient.view')).toBe(false)
  })

  it('signs in: keeps the token, the user and the permission keys', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    const auth = useAuthStore()
    await auth.login('dr.perera', 'secret-password')
    expect(authApi.login).toHaveBeenCalledWith('dr.perera', 'secret-password')
    expect(auth.isSignedIn).toBe(true)
    expect(auth.accessToken).toBe('access-1')
    expect(auth.user?.displayName).toBe('Dr Perera')
    expect(auth.has('bed.allocate')).toBe(true)
    expect(auth.has('user.manage')).toBe(false)
  })

  it('stays signed out and rethrows when the sign-in is refused', async () => {
    vi.mocked(authApi.login).mockRejectedValue(refused(401))
    const auth = useAuthStore()
    await expect(auth.login('x', 'y')).rejects.toBeInstanceOf(ApiRequestError)
    expect(auth.isSignedIn).toBe(false)
  })

  it('never writes the password or the access token to browser storage', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    await useAuthStore().login('dr.perera', 'secret-password')
    const stored = JSON.stringify({ ...sessionStorage }) + JSON.stringify({ ...localStorage })
    expect(stored).not.toContain('secret-password')
    expect(stored).not.toContain('access-1')
  })

  it('refreshes: new tokens replace the old ones and the permissions are updated', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    const auth = useAuthStore()
    await auth.login('dr.perera', 'pw')
    const next = session({ accessToken: 'access-2', refreshToken: 'refresh-2' })
    next.user.permissions = ['patient.view']
    vi.mocked(authApi.refresh).mockResolvedValue(next)
    expect(await auth.refresh()).toBe('access-2')
    expect(authApi.refresh).toHaveBeenCalledWith('refresh-1')
    expect(auth.has('bed.allocate')).toBe(false)
  })

  it('does not sign the user back in when they sign out while a refresh is running', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    vi.mocked(authApi.logout).mockResolvedValue(undefined)
    const auth = useAuthStore()
    await auth.login('dr.perera', 'pw')
    let finish!: (s: SessionResponse) => void
    vi.mocked(authApi.refresh).mockReturnValue(new Promise((resolve) => (finish = resolve)))
    const pending = auth.refresh()
    await auth.logout()
    finish(session({ accessToken: 'late', refreshToken: 'late-r' }))
    expect(await pending).toBeNull()
    expect(auth.isSignedIn).toBe(false)
    expect(sessionStorage.getItem('ahms.refreshToken')).toBeNull()
  })

  it('shares one refresh between parallel callers', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    vi.mocked(authApi.refresh).mockResolvedValue(session({ accessToken: 'access-2' }))
    const auth = useAuthStore()
    await auth.login('dr.perera', 'pw')
    const results = await Promise.all([auth.refresh(), auth.refresh(), auth.restore()])
    expect(authApi.refresh).toHaveBeenCalledTimes(1)
    expect(results).toEqual(['access-2', 'access-2', true])
  })

  it('signs out when the refresh token is refused', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    vi.mocked(authApi.refresh).mockRejectedValue(refused(401))
    const auth = useAuthStore()
    await auth.login('dr.perera', 'pw')
    expect(await auth.refresh()).toBeNull()
    expect(auth.isSignedIn).toBe(false)
    expect(auth.permissions).toEqual([])
  })

  it('locks instead of signing out when a sign-in has run out, so typed work stays', async () => {
    vi.useFakeTimers()
    vi.mocked(authApi.login).mockResolvedValue(session({ sessionSecondsLeft: 60 }))
    vi.mocked(authApi.refresh).mockRejectedValue(refused(401))
    const auth = useAuthStore()
    await auth.login('dr.perera', 'pw')
    vi.advanceTimersByTime(60_000)
    expect(await auth.refresh()).toBeNull()
    expect(auth.isSignedIn).toBe(true)
    expect(auth.locked).toBe(true)
    expect(auth.refused).toBe(true)
    expect(auth.lockReason).toBe('ended')
    vi.useRealTimers()
  })

  it('stays signed in when the refresh fails only because the server cannot be reached', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    vi.mocked(authApi.refresh).mockRejectedValue(new ApiRequestError(0, NETWORK_ERROR))
    const auth = useAuthStore()
    await auth.login('dr.perera', 'pw')
    expect(await auth.refresh()).toBeNull()
    expect(auth.isSignedIn).toBe(true)
  })

  it('restores a session after a page reload from the saved refresh token', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    await useAuthStore().login('dr.perera', 'pw')
    setActivePinia(createPinia()) // a reload: memory is gone, sessionStorage stays
    vi.mocked(authApi.refresh).mockResolvedValue(session({ accessToken: 'access-3' }))
    const auth = useAuthStore()
    expect(await auth.restore()).toBe(true)
    expect(auth.accessToken).toBe('access-3')
  })

  it('has nothing to restore when no refresh token was saved', async () => {
    expect(await useAuthStore().restore()).toBe(false)
    expect(authApi.refresh).not.toHaveBeenCalled()
  })

  it('signs out: tells the server, clears memory and the saved refresh token', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    vi.mocked(authApi.logout).mockResolvedValue(undefined)
    const auth = useAuthStore()
    await auth.login('dr.perera', 'pw')
    await auth.logout()
    expect(authApi.logout).toHaveBeenCalledWith('refresh-1')
    expect(auth.isSignedIn).toBe(false)
    expect(await auth.restore()).toBe(false)
  })

  it('signs out locally even when the server cannot be reached', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    vi.mocked(authApi.logout).mockRejectedValue(new ApiRequestError(0, NETWORK_ERROR))
    const auth = useAuthStore()
    await auth.login('dr.perera', 'pw')
    await auth.logout()
    expect(auth.isSignedIn).toBe(false)
  })

  it('locks, and unlocks only with the right password', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    const auth = useAuthStore()
    await auth.login('dr.perera', 'pw')
    auth.lock()
    expect(auth.locked).toBe(true)
    vi.mocked(authApi.login).mockRejectedValueOnce(refused(401))
    await expect(auth.unlock('wrong')).rejects.toBeInstanceOf(ApiRequestError)
    expect(auth.locked).toBe(true)
    await auth.unlock('pw')
    expect(authApi.login).toHaveBeenLastCalledWith('dr.perera', 'pw')
    expect(auth.locked).toBe(false)
  })

  it('stays locked after a page reload', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    const first = useAuthStore()
    await first.login('dr.perera', 'pw')
    first.lock()
    setActivePinia(createPinia())
    vi.mocked(authApi.refresh).mockResolvedValue(session())
    const auth = useAuthStore()
    await auth.restore()
    expect(auth.locked).toBe(true)
  })

  it('tells the server when it locks', async () => {
    const auth = await lockedStore()
    expect(authApi.lock).toHaveBeenCalledWith('refresh-1', false)
    auth.lock()
    expect(authApi.lock).toHaveBeenCalledTimes(2)
  })

  it('stays locked when the server says so, also when the browser forgot the lock', async () => {
    await lockedStore()
    sessionStorage.removeItem('ahms.locked')
    setActivePinia(createPinia())
    vi.mocked(authApi.refresh).mockResolvedValue(session({ lock: 'LOCKED' }))
    const auth = useAuthStore()
    await auth.restore()
    expect(auth.locked).toBe(true)
    expect(auth.lockState).toBe('LOCKED')
  })

  it('sends the lock again after a reload when the server did not get it', async () => {
    vi.mocked(authApi.lock).mockRejectedValue(new ApiRequestError(0, NETWORK_ERROR))
    await lockedStore()
    vi.mocked(authApi.lock).mockReset()
    setActivePinia(createPinia())
    vi.mocked(authApi.refresh).mockResolvedValue(session({ refreshToken: 'refresh-2' }))
    await useAuthStore().restore()
    expect(authApi.lock).toHaveBeenCalledWith('refresh-2', false)
  })

  it('sends the lock again at a renewal when the server did not get it', async () => {
    const auth = await lockedStore()
    vi.mocked(authApi.lock).mockClear()
    vi.mocked(authApi.refresh).mockResolvedValue(session({ refreshToken: 'refresh-2' }))
    await auth.refresh()
    expect(authApi.lock).toHaveBeenCalledWith('refresh-2', false)
  })

  it('keeps a waiting-room lock a waiting-room lock after a reload', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    const first = useAuthStore()
    await first.login('dr.perera', 'pw')
    first.lock(true)
    expect(authApi.lock).toHaveBeenCalledWith('refresh-1', true)
    vi.mocked(authApi.lock).mockClear()
    setActivePinia(createPinia())
    vi.mocked(authApi.refresh).mockResolvedValue(session())
    const auth = useAuthStore()
    await auth.restore()
    expect(auth.locked).toBe(true)
    expect(authApi.lock).toHaveBeenCalledWith('refresh-1', true)
  })

  it('does not lock the new session of an unlock', async () => {
    const auth = await lockedStore()
    vi.mocked(authApi.lock).mockClear()
    await auth.unlock('pw')
    expect(auth.locked).toBe(false)
    expect(auth.lockState).toBeNull()
    expect(authApi.lock).not.toHaveBeenCalled()
  })

  async function lockedStore() {
    vi.mocked(authApi.login).mockResolvedValue(session())
    const auth = useAuthStore()
    await auth.login('dr.perera', 'pw')
    auth.lock()
    return auth
  }

  it('keeps the locked screen when the renewal is refused', async () => {
    const auth = await lockedStore()
    vi.mocked(authApi.refresh).mockRejectedValue(refused(401))
    expect(await auth.refresh()).toBeNull()
    expect(auth.isSignedIn).toBe(true)
    expect(auth.locked).toBe(true)
    expect(auth.user?.id).toBe('u1')
  })

  it('records a refused renewal even on a locked screen', async () => {
    const auth = await lockedStore()
    vi.mocked(authApi.refresh).mockRejectedValue(refused(401))

    await auth.refresh()

    expect(auth.refused).toBe(true)
    expect(auth.isSignedIn).toBe(true)
  })

  it('signs out after a reload while locked when the saved token is refused', async () => {
    await lockedStore()
    setActivePinia(createPinia())
    vi.mocked(authApi.refresh).mockRejectedValue(refused(401))
    const auth = useAuthStore()
    expect(await auth.restore()).toBe(false)
    expect(sessionStorage.getItem('ahms.refreshToken')).toBeNull()
  })

  it('stays signed in when the server fails to answer a renewal properly', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    vi.mocked(authApi.refresh).mockRejectedValue(refused(503))
    const auth = useAuthStore()
    await auth.login('dr.perera', 'pw')
    expect(await auth.refresh()).toBeNull()
    expect(auth.isSignedIn).toBe(true)
  })

  it('stays signed in when the proxy answers a renewal with too many requests', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    vi.mocked(authApi.refresh).mockRejectedValue(refused(429))
    const auth = useAuthStore()
    await auth.login('dr.perera', 'pw')
    expect(await auth.refresh()).toBeNull()
    expect(auth.isSignedIn).toBe(true)
    expect(sessionStorage.getItem('ahms.refreshToken')).toBe('refresh-1')
  })

  it('does not mark a locked screen refused for too many requests', async () => {
    vi.mocked(authApi.login).mockResolvedValue(session())
    vi.mocked(authApi.refresh).mockRejectedValue(refused(429))
    const auth = useAuthStore()
    await auth.login('dr.perera', 'pw')
    auth.lock()
    expect(await auth.refresh()).toBeNull()
    expect(auth.refused).toBe(false)
  })

  it('ends the old server session after an unlock, ignoring errors', async () => {
    const auth = await lockedStore()
    vi.mocked(authApi.login).mockResolvedValue(session({ refreshToken: 'refresh-2' }))
    vi.mocked(authApi.logout).mockRejectedValue(new ApiRequestError(0, NETWORK_ERROR))
    await auth.unlock('pw')
    expect(authApi.logout).toHaveBeenCalledExactlyOnceWith('refresh-1')
    expect(auth.locked).toBe(false)
    expect(auth.refreshToken).toBe('refresh-2')
  })

  it('stays signed out when the user signs out while an unlock is waiting', async () => {
    const auth = useAuthStore()
    auth.apply(session())
    auth.lock()
    let answer!: (value: SessionResponse) => void
    vi.mocked(authApi.login).mockReturnValue(new Promise((resolve) => (answer = resolve)))
    const unlocking = auth.unlock('pw')
    await auth.logout()
    answer(session({ accessToken: 'access-2', refreshToken: 'refresh-2' }))
    await unlocking
    expect(auth.isSignedIn).toBe(false)
    expect(JSON.stringify({ ...sessionStorage })).not.toContain('refresh-2')
    expect(authApi.logout).toHaveBeenCalledWith('refresh-2') // the server session it started is ended too
  })

  it('ignores a renewal of the old session that answers after an unlock', async () => {
    const auth = await lockedStore()
    let finish!: (s: SessionResponse) => void
    vi.mocked(authApi.refresh).mockReturnValue(new Promise((resolve) => (finish = resolve)))
    const pending = auth.refresh()
    vi.mocked(authApi.login).mockResolvedValue(session({ refreshToken: 'refresh-2' }))
    await auth.unlock('pw')
    finish(session({ refreshToken: 'late' }))
    expect(await pending).toBeNull()
    expect(auth.refreshToken).toBe('refresh-2')
  })

  it('does nothing when asked to lock while signed out', () => {
    const auth = useAuthStore()
    auth.lock()
    expect(auth.locked).toBe(false)
  })
})

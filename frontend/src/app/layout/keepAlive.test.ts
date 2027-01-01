import { flushPromises } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import * as authApi from '../../core/auth/authApi'
import type { SessionUser } from '../../core/auth/session'
import { ApiRequestError } from '../../core/http/apiError'
import { mountApp, testUser } from '../../test/mountApp'

vi.mock('../../core/auth/authApi')

const session = (user: SessionUser) => ({ accessToken: 'a2', refreshToken: 'r2', user })
const activity = () => window.dispatchEvent(new KeyboardEvent('keydown'))
const advance = async (seconds: number) => {
  await vi.advanceTimersByTimeAsync(seconds * 1000)
  await flushPromises()
}

describe('session keep-alive', () => {
  let app: Awaited<ReturnType<typeof mountApp>>
  // Timeout 90 s, so the keep-alive tick is every 30 s.
  const user = testUser({ idleTimeoutSeconds: 90 })

  beforeEach(async () => {
    vi.resetAllMocks()
    sessionStorage.clear()
    document.body.innerHTML = ''
    vi.useFakeTimers({
      toFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'Date'],
    })
    vi.mocked(authApi.refresh).mockResolvedValue(session(user))
    app = await mountApp('/', user)
  })
  afterEach(() => {
    app.wrapper.unmount()
    vi.useRealTimers()
  })

  it('renews at the next tick after activity, once', async () => {
    await advance(10)
    activity()
    await advance(19)
    expect(authApi.refresh).not.toHaveBeenCalled()
    await advance(1)
    expect(authApi.refresh).toHaveBeenCalledTimes(1)
    await advance(30)
    expect(authApi.refresh).toHaveBeenCalledTimes(1)
  })

  // The next tick would be at 90 s, when the server may already have ended the session.
  it('renews right after activity that follows a quiet time', async () => {
    await advance(70)
    expect(authApi.refresh).not.toHaveBeenCalled()
    activity()
    await advance(1)
    expect(authApi.refresh).toHaveBeenCalledTimes(1)
    activity()
    await advance(1)
    expect(authApi.refresh).toHaveBeenCalledTimes(1)
  })

  // The answer would be lost with the page, and the reloaded page would send a used refresh token.
  it('does not renew when the activity was the key or click that reloads the page', async () => {
    await advance(70)
    activity()
    window.dispatchEvent(new Event('beforeunload'))
    await advance(10)
    expect(authApi.refresh).not.toHaveBeenCalled()
    activity() // the user chose to stay on the page
    await advance(1)
    expect(authApi.refresh).toHaveBeenCalledTimes(1)
  })

  it('tries again soon, but not on every movement, while the server gives no answer', async () => {
    vi.mocked(authApi.refresh).mockRejectedValue(
      new ApiRequestError(0, {
        code: 'NETWORK',
        messageKey: 'error.network',
        fieldErrors: [],
        traceId: '',
      }),
    )
    await advance(65)
    for (let i = 0; i < 9; i++) {
      activity()
      await advance(1)
    }
    expect(authApi.refresh).toHaveBeenCalledTimes(1)
    await advance(2)
    activity()
    await advance(1)
    expect(authApi.refresh).toHaveBeenCalledTimes(2)
    expect(app.auth.isSignedIn).toBe(true)
  })

  it('counts the first idle time from the sign-in, not from when the screen appeared', async () => {
    app.wrapper.unmount()
    app = await mountApp('/', user, () => vi.setSystemTime(Date.now() + 5_000))
    await advance(84)
    expect(app.auth.locked).toBe(false)
    await advance(1)
    expect(app.auth.locked).toBe(true)
  })

  it('does not renew without activity', async () => {
    await advance(89)
    expect(authApi.refresh).not.toHaveBeenCalled()
  })

  it('locks at the next tick once the sign-in has run out, before the idle time', async () => {
    app.auth.endsAt = Date.now() + 45_000
    await advance(30)
    expect(app.auth.locked).toBe(false)
    await advance(30)
    expect(app.auth.locked).toBe(true)
    expect(app.auth.lockReason).toBe('ended')
  })

  it('never renews while locked', async () => {
    await advance(10)
    activity()
    app.auth.lock()
    await advance(300)
    expect(authApi.refresh).not.toHaveBeenCalled()
  })

  it('stops on sign-out', async () => {
    await advance(10)
    activity()
    await app.auth.logout()
    await advance(300)
    expect(authApi.refresh).not.toHaveBeenCalled()
  })

  it('stops when the shell is unmounted', async () => {
    await advance(10)
    activity()
    app.wrapper.unmount()
    await advance(300)
    expect(authApi.refresh).not.toHaveBeenCalled()
  })

  it('locks on the first activity after a sleep and does not renew', async () => {
    await advance(10)
    activity()
    vi.setSystemTime(Date.now() + 3_600_000)
    activity()
    expect(app.auth.locked).toBe(true)
    await advance(300)
    expect(authApi.refresh).not.toHaveBeenCalled()
  })

  it('locks instead of renewing when a tick is the first thing to run after a sleep', async () => {
    await advance(10)
    activity()
    vi.setSystemTime(Date.now() + 3_600_000)
    await advance(20)
    expect(app.auth.locked).toBe(true)
    expect(authApi.refresh).not.toHaveBeenCalled()
  })

  it('uses a changed idle timeout for the running timers', async () => {
    const shorter = testUser({ idleTimeoutSeconds: 30 })
    vi.mocked(authApi.refresh).mockResolvedValue(session(shorter))
    await advance(10)
    activity()
    await advance(21) // renewed at 30 s; the timeout is now 30 s, so the tick is every 10 s
    activity() // at 31 s: the lock is due at 61 s
    await advance(9)
    expect(authApi.refresh).toHaveBeenCalledTimes(2)
    await advance(20)
    expect(app.auth.locked).toBe(false)
    await advance(1)
    expect(app.auth.locked).toBe(true)
  })

  it('keeps the screen behind the lock when a renewal is refused', async () => {
    vi.mocked(authApi.refresh).mockRejectedValue(
      new ApiRequestError(401, {
        code: 'UNAUTHORIZED',
        messageKey: 'error.http.401',
        fieldErrors: [],
        traceId: '',
      }),
    )
    app.auth.lock()
    await app.auth.refresh()
    await flushPromises()
    expect(app.router.currentRoute.value.name).toBe('home')
    expect(document.body.querySelector('.lock-overlay')).not.toBeNull()
  })
})

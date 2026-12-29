import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { testUser } from '../../test/mountApp'
import { ApiRequestError, NETWORK_ERROR, UNKNOWN_ERROR } from '../http/apiError'
import * as authApi from './authApi'
import { useAuthStore } from './authStore'
import { PROBE_FIRST_MS, useReconnect } from './reconnect'

vi.mock('./authApi')

const answer = (status: number) =>
  new ApiRequestError(status, status === 0 ? NETWORK_ERROR : UNKNOWN_ERROR)

describe('the connection coming back during an offline session', () => {
  let wrapper: ReturnType<typeof mount> | undefined

  beforeEach(() => {
    vi.resetAllMocks()
    sessionStorage.clear()
    vi.useFakeTimers()
    setActivePinia(createPinia())
    vi.mocked(authApi.probe).mockRejectedValue(answer(401))
  })
  afterEach(() => {
    wrapper?.unmount()
    vi.useRealTimers()
  })

  function watching(offline = true) {
    const auth = useAuthStore()
    if (offline) auth.applyOffline(testUser())
    else auth.apply({ accessToken: 'a', refreshToken: 'r', user: testUser() })
    wrapper = mount(
      defineComponent({
        setup() {
          useReconnect()
          return () => h('div')
        },
      }),
    )
    return auth
  }
  const wait = (ms: number) => vi.advanceTimersByTimeAsync(ms)
  const goOnline = async () => {
    window.dispatchEvent(new Event('online'))
    await flushPromises()
  }

  it.each([401, 404, 405])('locks for the password once the server answers %s', async (status) => {
    vi.mocked(authApi.probe).mockRejectedValue(answer(status))
    const auth = watching()

    await wait(PROBE_FIRST_MS)

    expect(auth.locked).toBe(true)
    expect(auth.lockReason).toBe('reconnect')
  })

  it.each([0, 500, 503])('stays open while the server answers %s', async (status) => {
    vi.mocked(authApi.probe).mockRejectedValue(answer(status))
    const auth = watching()

    await wait(PROBE_FIRST_MS * 3)

    expect(authApi.probe).toHaveBeenCalledTimes(3)
    expect(auth.locked).toBe(false)
  })

  it('stays open when something else answers the probe with a success', async () => {
    vi.mocked(authApi.probe).mockResolvedValue()
    const auth = watching()

    await wait(PROBE_FIRST_MS * 3)

    expect(authApi.probe).toHaveBeenCalledTimes(3)
    expect(auth.locked).toBe(false)
  })

  it('does not lock on "online" alone', async () => {
    vi.mocked(authApi.probe).mockRejectedValue(answer(0))
    const auth = watching()
    await goOnline()
    expect(authApi.probe).toHaveBeenCalledTimes(1)
    expect(auth.locked).toBe(false)
  })

  it('asks at once when the browser says it is online', async () => {
    const auth = watching()
    await goOnline()
    expect(auth.locked).toBe(true)
  })

  it('asks nothing with a server session', async () => {
    watching(false)
    await goOnline()
    await wait(PROBE_FIRST_MS * 3)
    expect(authApi.probe).not.toHaveBeenCalled()
  })

  it('waits longer before locking again when the unlock stayed offline', async () => {
    const auth = watching()
    await wait(PROBE_FIRST_MS)

    auth.applyOffline(testUser()) // unlocked, but the sign-in got no answer
    await wait(PROBE_FIRST_MS)
    expect(auth.locked).toBe(false)
    await wait(PROBE_FIRST_MS)
    expect(auth.locked).toBe(true)
  })

  it('does nothing when the user signed out while it was asking', async () => {
    let fail!: (error: unknown) => void
    vi.mocked(authApi.probe).mockReturnValue(new Promise((_, reject) => (fail = reject)))
    const auth = watching()
    await wait(PROBE_FIRST_MS)

    await auth.logout()
    fail(answer(401))
    await flushPromises()

    expect(auth.locked).toBe(false)
  })
})

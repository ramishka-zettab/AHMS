import { flushPromises } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import * as authApi from '../../core/auth/authApi'
import { ApiRequestError } from '../../core/http/apiError'
import { messages } from '../../core/i18n'
import { mountApp, testUser } from '../../test/mountApp'

vi.mock('../../core/auth/authApi')

const overlay = () => document.body.querySelector('.lock-overlay')

describe('idle lock overlay', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    sessionStorage.clear()
    document.body.innerHTML = ''
  })
  afterEach(() => vi.useRealTimers())

  it('is hidden while the user is active', async () => {
    await mountApp()
    expect(overlay()).toBeNull()
  })

  it('locks after the idle timeout from the server setting', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] })
    const { auth } = await mountApp('/', testUser({ idleTimeoutSeconds: 60 }))
    vi.advanceTimersByTime(59_000)
    expect(auth.locked).toBe(false)
    vi.advanceTimersByTime(1_000)
    await flushPromises()
    expect(auth.locked).toBe(true)
    expect(overlay()).not.toBeNull()
    expect(document.body.textContent).toContain(messages.en.auth.lock.title)
  })

  it('locks after 15 minutes when the server sends no setting', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] })
    const { auth } = await mountApp()
    vi.advanceTimersByTime(15 * 60_000 - 1)
    expect(auth.locked).toBe(false)
    vi.advanceTimersByTime(1)
    expect(auth.locked).toBe(true)
  })

  it('unlocks with the right password and stays locked with a wrong one', async () => {
    const { auth } = await mountApp()
    auth.lock()
    await flushPromises()
    const input = () => document.body.querySelector<HTMLInputElement>('.lock-overlay input')!
    vi.mocked(authApi.login).mockRejectedValueOnce(
      new ApiRequestError(401, {
        code: 'U',
        messageKey: 'error.http.401',
        fieldErrors: [],
        traceId: '',
      }),
    )
    input().value = 'wrong'
    input().dispatchEvent(new Event('input'))
    document.body
      .querySelector('.lock-overlay form')!
      .dispatchEvent(new Event('submit', { cancelable: true }))
    await flushPromises()
    expect(auth.locked).toBe(true)
    expect(document.body.textContent).toContain(messages.en.auth.error.invalid)

    vi.mocked(authApi.login).mockResolvedValueOnce({
      accessToken: 'new',
      refreshToken: 'new-r',
      user: testUser(),
    })
    input().value = 'right'
    input().dispatchEvent(new Event('input'))
    document.body
      .querySelector('.lock-overlay form')!
      .dispatchEvent(new Event('submit', { cancelable: true }))
    await flushPromises()
    expect(authApi.login).toHaveBeenLastCalledWith('test.user', 'right')
    expect(auth.locked).toBe(false)
  })

  it('does not keep the old screen when another user comes back from an unlock', async () => {
    const { wrapper, router, auth } = await mountApp('/no-access')
    const before = wrapper.find('.v-main .v-container').element
    auth.lock()
    vi.mocked(authApi.login).mockResolvedValue({
      accessToken: 'new',
      refreshToken: 'new-r',
      user: testUser({ id: 'u2' }),
    })
    await auth.unlock('pw')
    await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('home'))
    await flushPromises()
    expect(wrapper.find('.v-main .v-container').element).not.toBe(before)
  })
})

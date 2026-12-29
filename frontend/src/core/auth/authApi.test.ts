import { describe, expect, it, vi } from 'vitest'
import { createHttpClient } from '../http/client'
import * as authApi from './authApi'

vi.mock('../http/client')

describe('auth calls', () => {
  // A server that accepts the connection and never answers must count as "no answer", or an offline
  // sign-in would wait for ever.
  it('gives up on a sign-in that gets no answer', async () => {
    const session = { accessToken: 'a', refreshToken: 'r', user: {} }
    const post = vi.fn().mockResolvedValue({ data: session })
    vi.mocked(createHttpClient).mockReturnValue({ post } as never)

    await authApi.login('a', 'b')

    expect(post.mock.calls[0]![2]).toMatchObject({ timeout: authApi.LOGIN_TIMEOUT_MS })
    expect(authApi.LOGIN_TIMEOUT_MS).toBeGreaterThan(0)
  })

  // Without this a reload against a hung server would leave the page blank.
  it('gives up on a renewal that gets no answer', async () => {
    const session = { accessToken: 'a', refreshToken: 'r', user: {} }
    const post = vi.fn().mockResolvedValue({ data: session })
    vi.mocked(createHttpClient).mockReturnValue({ post } as never)

    await authApi.refresh('r')

    expect(post.mock.calls[0]![2]).toMatchObject({ timeout: authApi.LOGIN_TIMEOUT_MS })
  })

  it('probes with a call that carries no session', async () => {
    const get = vi.fn().mockResolvedValue({ data: {} })
    vi.mocked(createHttpClient).mockReturnValue({ get } as never)

    await authApi.probe()

    expect(createHttpClient).toHaveBeenLastCalledWith(__API_BASE_URL__)
    expect(get.mock.calls[0]![0]).toMatch(/^\/api\//)
    expect(get.mock.calls[0]![1]).toMatchObject({ skipAuthRefresh: true })
  })

  // A captive portal or a wrong proxy can answer 200 with a page of its own.
  it.each([
    ['sign-in', () => authApi.login('a', 'b')],
    ['renewal', () => authApi.refresh('r')],
  ])('counts a %s answer that is not a session as no answer', async (_, call) => {
    const post = vi.fn().mockResolvedValue({ data: '<html>Sign in to the Wi-Fi</html>' })
    vi.mocked(createHttpClient).mockReturnValue({ post } as never)

    await expect(call()).rejects.toMatchObject({ status: 0 })
  })
})

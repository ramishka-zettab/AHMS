import { describe, expect, it, vi } from 'vitest'
import { createHttpClient } from '../http/client'
import * as authApi from './authApi'

vi.mock('../http/client')

describe('auth calls', () => {
  // A server that accepts the connection and never answers must count as "no answer", or an offline
  // sign-in would wait for ever.
  it('gives up on a sign-in that gets no answer', async () => {
    const post = vi.fn().mockResolvedValue({ data: {} })
    vi.mocked(createHttpClient).mockReturnValue({ post } as never)

    await authApi.login('a', 'b')

    expect(post.mock.calls[0]![2]).toMatchObject({ timeout: authApi.LOGIN_TIMEOUT_MS })
    expect(authApi.LOGIN_TIMEOUT_MS).toBeGreaterThan(0)
  })
})

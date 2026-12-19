import { AxiosError, type InternalAxiosRequestConfig } from 'axios'
import { describe, expect, it } from 'vitest'
import { ApiRequestError } from './apiError'
import { createHttpClient } from './client'

const UNAUTHORIZED = {
  code: 'UNAUTHORIZED',
  messageKey: 'error.http.401',
  fieldErrors: [],
  traceId: 't',
}

/** A fake server: a request is accepted only with the Bearer token `valid`; anything else is a 401. */
function setup(refresh: () => Promise<string | null>, initialToken = 'stale') {
  let token: string | null = initialToken
  const seen: Array<{ url: string | undefined; auth: unknown }> = []
  const client = createHttpClient(
    'http://api.test',
    () => token,
    async () => {
      const next = await refresh()
      token = next
      return next
    },
  )
  client.defaults.adapter = async (config: InternalAxiosRequestConfig) => {
    const auth = config.headers.get('Authorization')
    seen.push({ url: config.url, auth })
    if (auth === 'Bearer valid') {
      return { status: 200, data: { ok: true }, statusText: '', headers: {}, config }
    }
    throw new AxiosError('unauthorized', 'ERR_BAD_REQUEST', config, null, {
      status: 401,
      data: UNAUTHORIZED,
      statusText: '',
      headers: {},
      config,
    })
  }
  return { client, seen }
}

describe('http client token refresh', () => {
  it('refreshes once on a 401 and retries the request with the new token', async () => {
    let refreshes = 0
    const { client, seen } = setup(async () => {
      refreshes += 1
      return 'valid'
    })
    const response = await client.get('/api/v1/things')
    expect(response.data).toEqual({ ok: true })
    expect(refreshes).toBe(1)
    expect(seen.map((s) => s.auth)).toEqual(['Bearer stale', 'Bearer valid'])
  })

  it('shares one refresh between requests that fail at the same time', async () => {
    let refreshes = 0
    const { client } = setup(async () => {
      refreshes += 1
      await Promise.resolve()
      return 'valid'
    })
    await Promise.all([client.get('/a'), client.get('/b'), client.get('/c')])
    expect(refreshes).toBe(1)
  })

  it('gives up with the 401 when the refresh fails, and does not loop', async () => {
    let refreshes = 0
    const { client, seen } = setup(async () => {
      refreshes += 1
      return null
    })
    const error = (await client.get('/a').catch((e: unknown) => e)) as ApiRequestError
    expect(error).toBeInstanceOf(ApiRequestError)
    expect(error.status).toBe(401)
    expect(refreshes).toBe(1)
    expect(seen).toHaveLength(1)
  })

  it('retries only once when the new token is also refused', async () => {
    let refreshes = 0
    const { client, seen } = setup(async () => {
      refreshes += 1
      return 'still-bad'
    })
    const error = (await client.get('/a').catch((e: unknown) => e)) as ApiRequestError
    expect(error.status).toBe(401)
    expect(refreshes).toBe(1)
    expect(seen).toHaveLength(2)
  })

  it('does not try to refresh a request marked as an auth call', async () => {
    let refreshes = 0
    const { client } = setup(async () => {
      refreshes += 1
      return 'valid'
    })
    const error = (await client
      .post('/api/v1/auth/login', {}, { skipAuthRefresh: true })
      .catch((e: unknown) => e)) as ApiRequestError
    expect(error.status).toBe(401)
    expect(refreshes).toBe(0)
  })
})

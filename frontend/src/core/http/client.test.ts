import { AxiosError, type InternalAxiosRequestConfig } from 'axios'
import { describe, expect, it } from 'vitest'
import { ApiRequestError } from './apiError'
import { createHttpClient } from './client'

const BASE = 'http://api.test'

function clientAnswering(
  answer: (config: InternalAxiosRequestConfig) => never | { status: number; data: unknown },
  token: string | null = null,
) {
  const client = createHttpClient(BASE, () => token)
  client.defaults.adapter = async (config) => {
    const result = answer(config)
    return { ...result, statusText: '', headers: {}, config }
  }
  return client
}

function failingWith(status: number, data: unknown) {
  return clientAnswering((config) => {
    throw new AxiosError('failed', 'ERR_BAD_REQUEST', config, null, {
      status,
      data,
      statusText: '',
      headers: {},
      config,
    })
  })
}

describe('http client', () => {
  it('uses the base URL', async () => {
    let seen = ''
    const client = clientAnswering((config) => {
      seen = `${config.baseURL}${config.url}`
      return { status: 200, data: {} }
    })
    await client.get('/api/v1/ping')
    expect(seen).toBe(`${BASE}/api/v1/ping`)
  })

  it('sends the access token as a Bearer header when signed in', async () => {
    let header: unknown
    const client = clientAnswering((config) => {
      header = config.headers.get('Authorization')
      return { status: 200, data: {} }
    }, 'abc')
    await client.get('/x')
    expect(header).toBe('Bearer abc')
  })

  it('sends no Authorization header when nobody is signed in', async () => {
    let header: unknown = 'unset'
    const client = clientAnswering((config) => {
      header = config.headers.get('Authorization')
      return { status: 200, data: {} }
    })
    await client.get('/x')
    expect(header).toBeUndefined()
  })

  it('turns the backend error body into an ApiRequestError', async () => {
    const body = {
      code: 'VALIDATION_FAILED',
      messageKey: 'error.validation',
      fieldErrors: [{ field: 'name', messageKey: 'validation.NotBlank' }],
      traceId: 'abc123',
    }
    const error = await failingWith(400, body)
      .get('/x')
      .catch((e: unknown) => e)
    expect(error).toBeInstanceOf(ApiRequestError)
    expect((error as ApiRequestError).status).toBe(400)
    expect((error as ApiRequestError).apiError).toEqual(body)
  })

  it('maps a response that is not the error shape to a generic error', async () => {
    const error = (await failingWith(502, '<html>bad gateway</html>')
      .get('/x')
      .catch((e: unknown) => e)) as ApiRequestError
    expect(error.status).toBe(502)
    expect(error.apiError.messageKey).toBe('error.unknown')
  })

  it('reads the error body of a file request, which arrives as a Blob', async () => {
    const body = {
      code: 'VALIDATION_FAILED',
      messageKey: 'error.validation',
      fieldErrors: [{ field: 'range', messageKey: 'validation.TooManyRows' }],
      traceId: 't1',
    }
    const error = (await failingWith(400, new Blob([JSON.stringify(body)]))
      .get('/x', { responseType: 'blob' })
      .catch((e: unknown) => e)) as ApiRequestError
    expect(error.apiError).toEqual(body)

    const other = (await failingWith(502, new Blob(['<html>']))
      .get('/x')
      .catch((e: unknown) => e)) as ApiRequestError
    expect(other.apiError.messageKey).toBe('error.unknown')
  })

  it('maps no response at all to a network error', async () => {
    const client = clientAnswering((config) => {
      throw new AxiosError('Network Error', 'ERR_NETWORK', config)
    })
    const error = (await client.get('/x').catch((e: unknown) => e)) as ApiRequestError
    expect(error.status).toBe(0)
    expect(error.apiError.code).toBe('NETWORK_ERROR')
    expect(error.apiError.messageKey).toBe('error.network')
  })
})

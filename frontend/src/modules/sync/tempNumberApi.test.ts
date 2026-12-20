import { describe, expect, it } from 'vitest'
import { createHttpClient } from '../../core/http/client'
import { createTempNumbersApi } from './tempNumberApi'

function recordingClient(data: unknown) {
  const seen: { method?: string; url?: string; params?: unknown }[] = []
  const client = createHttpClient('http://api.test')
  client.defaults.adapter = async (config) => {
    seen.push({ method: config.method, url: config.url, params: config.params })
    return { status: 200, statusText: '', headers: {}, config, data }
  }
  return { client, seen }
}

describe('temp numbers api', () => {
  it('asks for the pending temporary numbers of a permanent number', async () => {
    const { client, seen } = recordingClient([])
    await createTempNumbersApi(client).pending('PID000123')
    expect(seen[0]).toMatchObject({
      method: 'get',
      url: '/api/v1/sync/temp-numbers',
      params: { permanentNumber: 'PID000123' },
    })
  })

  it('marks one mapping as reissued with POST', async () => {
    const { client, seen } = recordingClient(undefined)
    await createTempNumbersApi(client).markReissued(7)
    expect(seen[0]).toMatchObject({ method: 'post', url: '/api/v1/sync/temp-numbers/7/reissued' })
  })
})

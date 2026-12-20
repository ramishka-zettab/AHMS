import { describe, expect, it } from 'vitest'
import { createHttpClient } from '../../core/http/client'
import { createNumberSequencesApi } from './api'

function recordingClient(data: unknown) {
  const seen: { method?: string; url?: string; body?: unknown }[] = []
  const client = createHttpClient('http://api.test')
  client.defaults.adapter = async (config) => {
    seen.push({
      method: config.method,
      url: config.url,
      body: config.data ? JSON.parse(config.data) : undefined,
    })
    return { status: 200, statusText: '', headers: {}, config, data }
  }
  return { client, seen }
}

describe('number sequences api', () => {
  it('lists the sequences', async () => {
    const { client, seen } = recordingClient([])
    await createNumberSequencesApi(client).list()
    expect(seen[0]).toMatchObject({ method: 'get', url: '/api/v1/admin/number-sequences' })
  })

  it('changes a format with PUT and only sends the format', async () => {
    const { client, seen } = recordingClient({})
    await createNumberSequencesApi(client).changeFormat('PATIENT', 'PID{NNNNNN}')
    expect(seen[0]).toMatchObject({
      method: 'put',
      url: '/api/v1/admin/number-sequences/PATIENT',
      body: { format: 'PID{NNNNNN}' },
    })
  })

  it('previews a format with POST and returns the next number', async () => {
    const { client, seen } = recordingClient({ next: 'PID000001' })
    const result = await createNumberSequencesApi(client).preview('PATIENT', 'PID{NNNNNN}')
    expect(seen[0]).toMatchObject({
      method: 'post',
      url: '/api/v1/admin/number-sequences/PATIENT/preview',
      body: { format: 'PID{NNNNNN}' },
    })
    expect(result).toEqual({ next: 'PID000001' })
  })
})

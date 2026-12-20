import { describe, expect, it } from 'vitest'
import { createHttpClient } from '../../core/http/client'
import { createDuplicatesApi } from './api'

function recordingClient(data: unknown) {
  const seen: { method?: string; url?: string; params?: unknown; body?: unknown }[] = []
  const client = createHttpClient('http://api.test')
  client.defaults.adapter = async (config) => {
    seen.push({
      method: config.method,
      url: config.url,
      params: config.params,
      body: config.data ? JSON.parse(config.data) : undefined,
    })
    return { status: 200, statusText: '', headers: {}, config, data }
  }
  return { client, seen }
}

describe('duplicates api', () => {
  it('lists the flags of one status, paged', async () => {
    const { client, seen } = recordingClient({ items: [] })
    await createDuplicatesApi(client).list('OPEN', 2, 20)
    expect(seen[0]).toMatchObject({
      method: 'get',
      url: '/api/v1/patients/duplicates',
      params: { status: 'OPEN', page: 2, size: 20 },
    })
  })

  it('sends the reason for "not the same person"', async () => {
    const { client, seen } = recordingClient({})
    await createDuplicatesApi(client).notDuplicate(7, 'Different birth dates')
    expect(seen[0]).toMatchObject({
      method: 'post',
      url: '/api/v1/patients/duplicates/7/not-duplicate',
      body: { reason: 'Different birth dates' },
    })
  })

  it('sends the chosen primary patient to confirm', async () => {
    const { client, seen } = recordingClient({})
    await createDuplicatesApi(client).confirm(7, 42)
    expect(seen[0]).toMatchObject({
      method: 'post',
      url: '/api/v1/patients/duplicates/7/confirm',
      body: { primaryPatientId: 42 },
    })
  })

  it('undoes a decision with no body', async () => {
    const { client, seen } = recordingClient({})
    await createDuplicatesApi(client).undo(7)
    expect(seen[0]).toMatchObject({ method: 'post', url: '/api/v1/patients/duplicates/7/undo' })
    expect(seen[0]?.body).toBeUndefined()
  })
})

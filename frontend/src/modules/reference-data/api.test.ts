import { describe, expect, it } from 'vitest'
import { createHttpClient } from '../../core/http/client'
import { createReferenceDataApi } from './api'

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

describe('reference data api', () => {
  it('reads one list and encodes the key', async () => {
    const { client, seen } = recordingClient({ key: 'title', name: 'Titles', items: [] })
    await createReferenceDataApi(client).getList('title')
    expect(seen[0]).toMatchObject({ method: 'get', url: '/api/v1/reference-data/title' })
  })

  it('adds and updates items through the admin paths and never deletes', async () => {
    const { client, seen } = recordingClient({})
    const api = createReferenceDataApi(client)
    const labels = { en: 'Mr', si: null, ta: null }
    await api.addItem('title', 'MR', { labels, sortOrder: null })
    await api.updateItem('title', 'MR', { labels, sortOrder: 5, active: false })
    expect(seen[0]).toMatchObject({
      method: 'post',
      url: '/api/v1/admin/reference-data/title/items',
    })
    expect(seen[0].body).toMatchObject({ code: 'MR' })
    expect(seen[1]).toMatchObject({
      method: 'put',
      url: '/api/v1/admin/reference-data/title/items/MR',
    })
    expect(seen[1].body).toMatchObject({ active: false, sortOrder: 5 })
    expect('deleteItem' in api).toBe(false)
  })
})

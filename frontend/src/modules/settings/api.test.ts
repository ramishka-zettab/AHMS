import { describe, expect, it } from 'vitest'
import { createHttpClient } from '../../core/http/client'
import { createSettingsApi } from './api'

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

describe('settings api', () => {
  it('lists the settings and the clinical settings', async () => {
    const { client, seen } = recordingClient([])
    const api = createSettingsApi(client)
    await api.list()
    await api.listClinical()
    expect(seen.map((s) => [s.method, s.url])).toEqual([
      ['get', '/api/v1/admin/settings'],
      ['get', '/api/v1/clinical-settings'],
    ])
  })

  it('saves the changes in the body, never in the URL', async () => {
    const { client, seen } = recordingClient([])
    const changes = [{ key: 'money.tax_rate', value: '8', lockVersion: 2 }]
    await createSettingsApi(client).save(changes)
    expect(seen[0]).toEqual({ method: 'put', url: '/api/v1/admin/settings', body: { changes } })
  })

  it('reads the history of one setting', async () => {
    const { client, seen } = recordingClient([])
    await createSettingsApi(client).history('money.tax_rate')
    expect(seen[0]).toMatchObject({
      method: 'get',
      url: '/api/v1/admin/settings/money.tax_rate/history',
    })
  })

  it('approves and rejects with the lock version', async () => {
    const { client, seen } = recordingClient({})
    const api = createSettingsApi(client)
    await api.approve('ward.round_times', 3)
    await api.reject('ward.round_times', 4)
    expect(seen).toEqual([
      {
        method: 'post',
        url: '/api/v1/clinical-settings/ward.round_times/approve',
        body: { lockVersion: 3 },
      },
      {
        method: 'post',
        url: '/api/v1/clinical-settings/ward.round_times/reject',
        body: { lockVersion: 4 },
      },
    ])
  })
})

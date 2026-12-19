import axios, { type InternalAxiosRequestConfig } from 'axios'
import { describe, expect, it } from 'vitest'
import { createAuditApi, dayRangeToInstants } from './auditApi'

function clientCapturing(body: unknown) {
  const seen: InternalAxiosRequestConfig[] = []
  const client = axios.create({
    adapter: (config) => {
      seen.push(config)
      return Promise.resolve({ data: body, status: 200, statusText: 'OK', headers: {}, config })
    },
  })
  return { client, seen }
}

describe('dayRangeToInstants', () => {
  it('turns Colombo calendar days into an inclusive start and an exclusive end', () => {
    expect(dayRangeToInstants('2026-12-19', '2026-12-19')).toEqual({
      from: '2026-12-18T18:30:00.000Z',
      to: '2026-12-19T18:30:00.000Z',
    })
  })

  it('leaves out a missing bound and ignores junk', () => {
    expect(dayRangeToInstants('', '')).toEqual({})
    expect(dayRangeToInstants('not a date', undefined)).toEqual({})
  })
})

describe('audit api', () => {
  it('sends only the filters that are set, with the page', async () => {
    const { client, seen } = clientCapturing({
      items: [],
      page: 1,
      size: 20,
      totalItems: 0,
      totalPages: 0,
    })
    await createAuditApi(client).search({ userId: 'u1', q: '  ', from: undefined }, 1, 20)
    expect(seen[0].url).toBe('/api/v1/audit/events')
    expect(seen[0].params).toEqual({ userId: 'u1', page: 1, size: 20 })
  })

  it('asks for the chain status', async () => {
    const { client, seen } = clientCapturing({ intact: true, rowsChecked: 3, firstBrokenId: null })
    const status = await createAuditApi(client).chainStatus()
    expect(seen[0].url).toBe('/api/v1/audit/chain-status')
    expect(status.intact).toBe(true)
  })

  it('downloads the export as a blob with the same filters', async () => {
    const { client, seen } = clientCapturing(new Blob(['id\r\n']))
    const blob = await createAuditApi(client).exportCsv({ q: 'LOGIN' })
    expect(seen[0].url).toBe('/api/v1/audit/events/export')
    expect(seen[0].params).toEqual({ q: 'LOGIN' })
    expect(seen[0].responseType).toBe('blob')
    expect(blob).toBeInstanceOf(Blob)
  })
})

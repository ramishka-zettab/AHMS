import type { AxiosInstance } from 'axios'
import { describe, expect, it, vi } from 'vitest'
import { createSyncStatusApi } from './syncStatusApi'

const client = (data: unknown) => {
  const get = vi.fn().mockResolvedValue({ data })
  return { get, api: createSyncStatusApi({ get } as unknown as AxiosInstance) }
}

describe('sync status api', () => {
  it('lists the registered computers', async () => {
    const { get, api } = client([{ shortName: 'REC1' }])
    await expect(api.devices()).resolves.toEqual([{ shortName: 'REC1' }])
    expect(get).toHaveBeenCalledWith('/api/v1/devices')
  })

  it('counts open clashes from the total, asking for one row only', async () => {
    const { get, api } = client({ items: [{}], totalItems: 7 })
    await expect(api.openClashes()).resolves.toBe(7)
    expect(get).toHaveBeenCalledWith('/api/v1/sync/conflicts', {
      params: { status: 'OPEN', page: 0, size: 1 },
    })
  })
})

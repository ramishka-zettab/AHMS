import type { AxiosInstance } from 'axios'
import { describe, expect, it, vi } from 'vitest'
import { createStockApi } from './api'

const client = () => {
  const get = vi.fn().mockResolvedValue({ data: 'answer' })
  return { get, api: createStockApi({ get } as unknown as AxiosInstance) }
}

describe('stock api', () => {
  it('only reads, from the counter stock paths', async () => {
    const { get, api } = client()
    await expect(api.items('oil', 1)).resolves.toBe('answer')
    await api.items('', 0, true)
    await api.ledger(5, 2)
    await api.lots(5)
    await api.alertLots('EXPIRED', 0)
    await api.alerts()
    expect(get.mock.calls).toEqual([
      ['/api/v1/pharmacy/stock/items', { params: { q: 'oil', page: 1 } }],
      ['/api/v1/pharmacy/stock/items', { params: { q: '', page: 0, lowOnly: true } }],
      ['/api/v1/pharmacy/stock/items/5/ledger', { params: { page: 2 } }],
      ['/api/v1/pharmacy/stock/items/5/lots'],
      ['/api/v1/pharmacy/stock/lots', { params: { status: 'EXPIRED', page: 0 } }],
      ['/api/v1/pharmacy/stock/alerts'],
    ])
  })
})

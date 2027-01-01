import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

const BASE = '/api/v1/billing'

export const CATEGORIES = ['CONSULTATION', 'BED', 'SERVICE', 'THERAPY', 'PACKAGE', 'OIL'] as const
export type PriceCategory = (typeof CATEGORIES)[number]

export interface PriceVersion {
  id: number
  amount: number
  previousAmount: number | null
  effectiveFrom: string
  reason: string
  status: 'APPROVED' | 'PENDING' | 'REJECTED'
  proposedBy: string
  proposedByName: string | null
  proposedAt: string
  decidedBy: string | null
  decidedByName: string | null
  decidedAt: string | null
}

export interface PriceItem {
  id: number
  category: PriceCategory
  nameEn: string
  nameSi: string | null
  nameTa: string | null
  price: number | null
  pending: PriceVersion | null
}

export interface NewPrice {
  amount: number
  effectiveFrom: string
  reason: string
}

export interface NewPriceItem {
  category: PriceCategory
  nameEn: string
  nameSi: string | null
  nameTa: string | null
  price: NewPrice
}

export function createPriceListApi(client: AxiosInstance = createAppHttpClient()) {
  const decide = async (versionId: number, decision: 'approve' | 'reject') =>
    (await client.post<PriceVersion>(`${BASE}/prices/${versionId}/${decision}`)).data
  return {
    async list(): Promise<PriceItem[]> {
      return (await client.get<PriceItem[]>(`${BASE}/price-items`)).data
    },
    async create(item: NewPriceItem): Promise<void> {
      await client.post(`${BASE}/price-items`, item)
    },
    async history(itemId: number): Promise<PriceVersion[]> {
      return (await client.get<PriceVersion[]>(`${BASE}/price-items/${itemId}/prices`)).data
    },
    async propose(itemId: number, price: NewPrice): Promise<PriceVersion> {
      return (await client.post<PriceVersion>(`${BASE}/price-items/${itemId}/prices`, price)).data
    },
    approve: (versionId: number) => decide(versionId, 'approve'),
    reject: (versionId: number) => decide(versionId, 'reject'),
  }
}

export type PriceListApi = ReturnType<typeof createPriceListApi>

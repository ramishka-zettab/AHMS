import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { ImportReport } from '../medicines/types'
import type { AlertLot, ItemLots, Page, StockItem } from '../stock/api'

const BASE = '/api/v1/stores/store1/items'
const DASHBOARD = '/api/v1/stores/store1/dashboard'
const TRANSFERS = '/api/v1/stores/transfers'

/** The unit and carton come from the store's item list; null for an item that is not on it. */
export interface Store1Item {
  stock: StockItem
  unit: string | null
  cartonSize: number | null
}

/** A pharmacy request to this store. Quantities are in the item's base unit. */
export interface Transfer {
  id: number
  transferNo: string
  status: string
  requestedAt: string
  lockVersion: number
  lines: {
    lineId: number
    itemName: string
    baseUnitCode: string
    qtyRequested: number
  }[]
}

export interface Store1Dashboard {
  items: number
  belowReorder: number
  expiring: number
  /** Null when the expiry warning setting is not set. */
  warningDays: number | null
  /** Null when the user may not see transfers. */
  requestsToIssue: number | null
  lowStock: StockItem[]
  expiringBatches: AlertLot[]
  requests: Transfer[]
}

export interface IssueLine {
  lineId: number
  qty: number
  unitCode: string
}

function upload(file: File): FormData {
  const body = new FormData()
  body.append('file', file)
  return body
}

export function createStore1Api(client: AxiosInstance = createAppHttpClient()) {
  return {
    async items(q: string, page: number): Promise<Page<Store1Item>> {
      return (await client.get<Page<Store1Item>>(BASE, { params: { q, page } })).data
    },
    async lots(itemId: number): Promise<ItemLots> {
      return (await client.get<ItemLots>(`${BASE}/${itemId}/lots`)).data
    },
    async checkImport(file: File): Promise<ImportReport> {
      return (await client.post<ImportReport>(`${BASE}/import/check`, upload(file))).data
    },
    async importFile(file: File): Promise<ImportReport> {
      return (await client.post<ImportReport>(`${BASE}/import`, upload(file))).data
    },
    async dashboard(): Promise<Store1Dashboard> {
      return (await client.get<Store1Dashboard>(DASHBOARD)).data
    },
    /** The pharmacy requests still waiting to be issued, newest first. */
    async requests(page: number): Promise<Page<Transfer>> {
      const params = { from: 'S1', status: 'REQUESTED', page }
      return (await client.get<Page<Transfer>>(TRANSFERS, { params })).data
    },
    async issue(id: number, lockVersion: number, lines: IssueLine[]): Promise<void> {
      await client.post(`${TRANSFERS}/${id}/issue`, { lockVersion, lines })
    },
    async reject(id: number, lockVersion: number, reason: string): Promise<void> {
      await client.post(`${TRANSFERS}/${id}/reject`, { lockVersion, reason })
    },
  }
}

export type Store1Api = ReturnType<typeof createStore1Api>

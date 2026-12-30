import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { ImportReport } from '../medicines/types'
import type { ItemLots, Page, StockItem } from '../stock/api'

const BASE = '/api/v1/stores/store1/items'

/** The unit and carton come from the store's item list; null for an item that is not on it. */
export interface Store1Item {
  stock: StockItem
  unit: string | null
  cartonSize: number | null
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
  }
}

export type Store1Api = ReturnType<typeof createStore1Api>

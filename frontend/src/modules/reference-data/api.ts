import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { RefItem, RefItemInput, RefList, RefSnapshot } from './types'

const BASE = '/api/v1/reference-data'
/** After this a list counts as unavailable, so a form can use the copy pulled to this computer. */
const LIST_TIMEOUT_MS = 15_000
const ADMIN_BASE = '/api/v1/admin/reference-data'

export function createReferenceDataApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    /** Active items of one list: what a form needs for a dropdown. */
    async getList(key: string): Promise<RefList> {
      const url = `${BASE}/${encodeURIComponent(key)}`
      return (await client.get<RefList>(url, { timeout: LIST_TIMEOUT_MS })).data
    },
    /** Every list with deactivated items too (needs settings.edit). */
    async getAllForAdmin(): Promise<RefSnapshot> {
      return (await client.get<RefSnapshot>(ADMIN_BASE)).data
    },
    async addItem(listKey: string, code: string, input: RefItemInput): Promise<RefItem> {
      const body = { code, labels: input.labels, sortOrder: input.sortOrder }
      return (
        await client.post<RefItem>(`${ADMIN_BASE}/${encodeURIComponent(listKey)}/items`, body)
      ).data
    },
    async updateItem(
      listKey: string,
      code: string,
      change: { labels: RefItem['labels']; sortOrder: number; active: boolean },
    ): Promise<RefItem> {
      const url = `${ADMIN_BASE}/${encodeURIComponent(listKey)}/items/${encodeURIComponent(code)}`
      return (await client.put<RefItem>(url, change)).data
    },
  }
}

export type ReferenceDataApi = ReturnType<typeof createReferenceDataApi>

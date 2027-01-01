import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

/** The types that have a source today. The API also accepts types of modules not built yet. */
export const HISTORY_TYPES = ['REGISTRATION', 'ALLERGY', 'VISIT', 'PRESCRIPTION'] as const

export interface HistoryEvent {
  type: string
  occurredAt: string
  reference: string | null
  sourceId: number
  /** Codes and text as typed; a key with no value is left out. */
  details: Record<string, string | undefined>
}

export interface HistoryPage {
  items: HistoryEvent[]
  page: number
  size: number
  totalItems: number
  totalPages: number
}

export function createHistoryApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    /** No types means all of them. */
    async history(id: number, types: string[], page: number, size: number): Promise<HistoryPage> {
      const params = new URLSearchParams({ page: String(page), size: String(size) })
      types.forEach((type) => params.append('type', type))
      return (await client.get<HistoryPage>(`/api/v1/patients/${id}/history`, { params })).data
    },
  }
}

export type HistoryApi = ReturnType<typeof createHistoryApi>

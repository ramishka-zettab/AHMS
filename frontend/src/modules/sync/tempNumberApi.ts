import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

const BASE = '/api/v1/sync/temp-numbers'

/** One temporary number and the permanent number that replaced it (AHMS-25). */
export interface TempNumberMapping {
  id: number
  deviceId: string
  docType: string
  tempNumber: string
  permanentNumber: string
  mappedAt: string
  reissuedAt: string | null
}

export function createTempNumbersApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    /** The temporary numbers of this permanent number whose printed documents have not been reissued yet. */
    async pending(permanentNumber: string): Promise<TempNumberMapping[]> {
      return (await client.get<TempNumberMapping[]>(BASE, { params: { permanentNumber } })).data
    },
    /** Says the printed documents now carry the permanent number; the banner stops showing it. */
    async markReissued(id: number): Promise<void> {
      await client.post(`${BASE}/${id}/reissued`)
    },
  }
}

export type TempNumbersApi = ReturnType<typeof createTempNumbersApi>

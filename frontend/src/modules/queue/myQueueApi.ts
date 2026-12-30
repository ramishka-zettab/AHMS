import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { MyQueue, MyQueueCounts } from './types'

const BASE = '/api/v1/opd/my-queue'

/** The signed-in doctor's own queue. No doctor id is sent: the server takes it from the session. */
export function createMyQueueApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async mine(): Promise<MyQueue> {
      return (await client.get<MyQueue>(BASE)).data
    },
    async counts(): Promise<MyQueueCounts> {
      return (await client.get<MyQueueCounts>(`${BASE}/counts`)).data
    },
    /** `currentTokenId` is what the screen shows, so a repeated click cannot skip a patient. */
    async callNext(currentTokenId: number | null): Promise<MyQueue> {
      return (await client.post<MyQueue>(`${BASE}/call-next`, { currentTokenId })).data
    },
  }
}

export type MyQueueApi = ReturnType<typeof createMyQueueApi>

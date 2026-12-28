import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { DisplayRoom, QueueBoard, QueueRoom, QueueTicket } from './types'

const BASE = '/api/v1/opd/queue'

export function createQueueApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async board(): Promise<QueueBoard> {
      return (await client.get<QueueBoard>(BASE)).data
    },
    async display(): Promise<DisplayRoom[]> {
      return (await client.get<DisplayRoom[]>(`${BASE}/display`)).data
    },
    async ticket(tokenId: number): Promise<QueueTicket> {
      return (await client.get<QueueTicket>(`${BASE}/tokens/${tokenId}`)).data
    },
    /** `currentTokenId` is what the screen shows, so a repeated click cannot skip a patient. */
    async callNext(doctorId: number, currentTokenId: number | null): Promise<QueueRoom> {
      return (
        await client.post<QueueRoom>(`${BASE}/doctors/${doctorId}/call-next`, { currentTokenId })
      ).data
    },
    async checkIn(appointmentId: number): Promise<QueueTicket> {
      return (await client.post<QueueTicket>(`${BASE}/appointments/${appointmentId}/check-in`)).data
    },
  }
}

export type QueueApi = ReturnType<typeof createQueueApi>

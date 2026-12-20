import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { DuplicateFlag, DuplicatePage, DuplicateStatus } from './types'

const BASE = '/api/v1/patients/duplicates'

export function createDuplicatesApi(client: AxiosInstance = createAppHttpClient()) {
  const one = (id: number) => `${BASE}/${id}`
  return {
    /** One page (0-based) of flags with this status, highest score first. */
    async list(status: DuplicateStatus, page: number, size: number): Promise<DuplicatePage> {
      return (await client.get<DuplicatePage>(BASE, { params: { status, page, size } })).data
    },
    /** "These are two different people." */
    async notDuplicate(id: number, reason: string): Promise<DuplicateFlag> {
      return (await client.post<DuplicateFlag>(`${one(id)}/not-duplicate`, { reason })).data
    },
    /** "These are the same person": links the pair and names the primary. Nothing is merged. */
    async confirm(id: number, primaryPatientId: number): Promise<DuplicateFlag> {
      return (await client.post<DuplicateFlag>(`${one(id)}/confirm`, { primaryPatientId })).data
    },
    /** Puts a decided flag back in the queue. */
    async undo(id: number): Promise<DuplicateFlag> {
      return (await client.post<DuplicateFlag>(`${one(id)}/undo`)).data
    },
  }
}

export type DuplicatesApi = ReturnType<typeof createDuplicatesApi>

import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

const BASE = '/api/v1/sync/held'

export const HELD_PAGE_SIZE = 20

/** A held offline entry without its content. Author, type and times are what the sealed copy says: not verified. */
export interface HeldEntry {
  id: number
  deviceId: string
  seq: number
  changeType: string
  authorId: string
  authorName: string | null
  senderId: string
  senderName: string | null
  eventAt: string | null
  enteredAt: string | null
  receivedAt: string
  /** Other open entries with the same number or key on this computer: at most one can be applied. */
  related: number[]
  /** Its number or key is settled, so it can only be refused. */
  alreadySettled: boolean
  /** False for the sender and the named author. */
  mayDecide: boolean
}

export interface HeldPage {
  items: HeldEntry[]
  page: number
  size: number
  totalItems: number
  totalPages: number
}

export interface HeldDetail {
  entry: HeldEntry
  /** Can hold patient data. Unverified: it may have any shape. */
  payload: unknown
  cannotOpen: boolean
}

export interface HeldDecision {
  id: number
  /** `OPEN`: nothing was done, and `code` says why. */
  status: 'APPROVED' | 'REFUSED' | 'OPEN'
  code: string | null
  entityId: string | null
}

export function createHeldApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    /** One page (0-based) of the open entries, ordered by computer and number. */
    async list(page: number, size: number): Promise<HeldPage> {
      return (await client.get<HeldPage>(BASE, { params: { page, size } })).data
    },
    /** The server audits every call, so call it only when the person asks to open the entry. */
    async get(id: number): Promise<HeldDetail> {
      return (await client.get<HeldDetail>(`${BASE}/${id}`)).data
    },
    async approve(id: number): Promise<HeldDecision> {
      return (await client.post<HeldDecision>(`${BASE}/${id}/approve`)).data
    },
    async refuse(id: number): Promise<HeldDecision> {
      return (await client.post<HeldDecision>(`${BASE}/${id}/refuse`)).data
    },
  }
}

export type HeldApi = ReturnType<typeof createHeldApi>

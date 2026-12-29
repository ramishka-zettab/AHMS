import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

const BASE = '/api/v1/sync/conflicts'

export const CONFLICT_STATUSES = ['OPEN', 'RESOLVED'] as const
export type ConflictStatus = (typeof CONFLICT_STATUSES)[number]
export const CONFLICT_PAGE_SIZE = 20
/** Same limit as `correction_ref` on the server. */
export const REFERENCE_MAX_LENGTH = 100

/** Field name to text; null when empty. */
export type ConflictValues = Record<string, string | null>

export interface Conflict {
  id: number
  kind: 'RECORD' | 'STOCK' | 'MONEY'
  status: ConflictStatus
  entity: string
  entityId: string
  label: string | null
  deviceId: string
  serverDeviceId: string | null
  eventAt: string
  /** True when the user may not see the record; the label and values are then null. */
  valuesHidden: boolean
  deviceValues: ConflictValues | null
  serverValues: ConflictValues | null
  currentValues: ConflictValues | null
  currentVersion: number | null
  resolution: string | null
  correctionRef: string | null
}

export interface ConflictPage {
  items: Conflict[]
  page: number
  size: number
  totalItems: number
  totalPages: number
}

export interface Resolution {
  choice: 'KEEP_SERVER' | 'KEEP_DEVICE' | 'MERGE' | 'CORRECTED'
  deviceFields?: string[]
  serverVersion?: number
  correctionRef?: string
}

export function createConflictsApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    /** One page (0-based) of clashes with this status, oldest first. */
    async list(status: ConflictStatus, page: number, size: number): Promise<ConflictPage> {
      return (await client.get<ConflictPage>(BASE, { params: { status, page, size } })).data
    },
    async get(id: number): Promise<Conflict> {
      return (await client.get<Conflict>(`${BASE}/${id}`)).data
    },
    async resolve(id: number, resolution: Resolution): Promise<Conflict> {
      return (await client.post<Conflict>(`${BASE}/${id}/resolve`, resolution)).data
    },
  }
}

export type ConflictsApi = ReturnType<typeof createConflictsApi>

import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

export interface AuditEntry {
  id: number
  /** ISO-8601 instant (UTC). */
  at: string
  userId: string
  deviceId: string | null
  ipAddress: string | null
  action: string
  entity: string
  entityId: string | null
  beforeHash: string | null
  afterHash: string | null
  /** Stored JSON text, or null. */
  details: string | null
}

export interface AuditPage {
  items: AuditEntry[]
  page: number
  size: number
  totalItems: number
  totalPages: number
}

export interface AuditChainStatus {
  intact: boolean
  rowsChecked: number
  firstBrokenId: number | null
}

/** Filters as the API takes them: `from` inclusive and `to` exclusive, both ISO-8601 instants. */
export interface AuditFilters {
  userId?: string
  from?: string
  to?: string
  q?: string
}

const BASE = '/api/v1/audit'
/** The hospital is in Sri Lanka (UTC+05:30, no daylight saving); calendar days are Colombo days. */
const HOSPITAL_UTC_OFFSET = '+05:30'
const MS_PER_DAY = 86_400_000
const DAY_PATTERN = /^\d{4}-\d{2}-\d{2}$/

function dayStart(day: string | undefined): number | null {
  if (!day || !DAY_PATTERN.test(day)) return null
  const ms = Date.parse(`${day}T00:00:00${HOSPITAL_UTC_OFFSET}`)
  return Number.isNaN(ms) ? null : ms
}

/** First and last calendar day (inclusive, Colombo time) as the API's inclusive start and exclusive end. */
export function dayRangeToInstants(
  fromDay: string | undefined,
  toDay: string | undefined,
): Pick<AuditFilters, 'from' | 'to'> {
  const range: Pick<AuditFilters, 'from' | 'to'> = {}
  const from = dayStart(fromDay)
  const to = dayStart(toDay)
  if (from !== null) range.from = new Date(from).toISOString()
  if (to !== null) range.to = new Date(to + MS_PER_DAY).toISOString()
  return range
}

function filterParams(filters: AuditFilters): Record<string, string> {
  const params: Record<string, string> = {}
  for (const [key, value] of Object.entries(filters)) {
    if (typeof value === 'string' && value.trim() !== '') params[key] = value.trim()
  }
  return params
}

export function createAuditApi(client: AxiosInstance) {
  return {
    async search(filters: AuditFilters, page: number, size: number): Promise<AuditPage> {
      const response = await client.get<AuditPage>(`${BASE}/events`, {
        params: { ...filterParams(filters), page, size },
      })
      return response.data
    },
    async chainStatus(): Promise<AuditChainStatus> {
      const response = await client.get<AuditChainStatus>(`${BASE}/chain-status`)
      return response.data
    },
    /** The CSV for the filters; the server records who exported it. */
    async exportCsv(filters: AuditFilters): Promise<Blob> {
      const response = await client.get<Blob>(`${BASE}/events/export`, {
        params: filterParams(filters),
        responseType: 'blob',
      })
      return response.data
    },
  }
}

export type AuditApi = ReturnType<typeof createAuditApi>

export function useAuditApi(): AuditApi {
  return createAuditApi(createAppHttpClient())
}

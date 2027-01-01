import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

const BASE = '/api/v1/reports'

export const RANGES = ['LAST_7_DAYS', 'LAST_30_DAYS', 'LAST_90_DAYS', 'CUSTOM'] as const
export type ReportRange = (typeof RANGES)[number]
export type ReportOutput = 'PDF' | 'CSV' | 'PRINT'

export interface ReportSummary {
  code: string
  title: string
  /** True for a report of today, which takes no period. */
  snapshot?: boolean
}

export interface ReportRequest {
  lang: string
  range: ReportRange
  /** `yyyy-MM-dd`, only for `CUSTOM`. */
  from?: string
  to?: string
}

/** One page of a report; titles, labels and cells are already in the asked language. */
export interface ReportView {
  code: string
  title: string
  from: string
  to: string
  columns: { key: string; label: string; numeric: boolean }[]
  rows: { items: string[][]; page: number; size: number; totalItems: number; totalPages: number }
}

export function createReportsApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async list(lang: string): Promise<ReportSummary[]> {
      return (await client.get<ReportSummary[]>(BASE, { params: { lang } })).data
    },
    async view(code: string, request: ReportRequest, page: number): Promise<ReportView> {
      const params = { ...request, page }
      return (await client.get<ReportView>(`${BASE}/${code}`, { params })).data
    },
    /** The file; the server logs every export and print. */
    async exportFile(code: string, output: ReportOutput, request: ReportRequest): Promise<Blob> {
      const body = { ...request, output }
      const url = `${BASE}/${code}/exports`
      return (await client.post<Blob>(url, body, { responseType: 'blob' })).data
    },
  }
}

export type ReportsApi = ReturnType<typeof createReportsApi>

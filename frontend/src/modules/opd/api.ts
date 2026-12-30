import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import { fetchPrivacyNotice } from '../registration/api'
import type { QueueTicket, VisitType } from '../queue/types'

const BASE = '/api/v1/opd'

export interface DoctorOnDuty {
  doctorId: number
  name: string
  title: string | null
  room: string | null
  from: string | null
  to: string | null
  onDuty: boolean
  waiting: number
  estimatedWaitMinutes: number | null
}

export interface WalkInRequest {
  patientId: number
  doctorId: number
  visitType: VisitType
  reason: string | null
  complaint: string | null
}

export interface WalkInResult {
  ticket: QueueTicket
  ahead: number
  estimatedWaitMinutes: number | null
}

export interface VisitRow {
  visitId: number
  visitNo: string
  arrivedAt: string
  tokenNo: string | null
  patientId: number
  pid: string
  patientName: string
  doctorId: number
  doctorName: string
  room: string | null
  visitType: VisitType
  status: 'WAITING' | 'IN_CONSULTATION' | 'COMPLETED'
  billing: 'NO_CHARGE' | 'OPEN' | 'TO_BILL' | 'BILLED'
}

export interface TodayVisits {
  summary: { visits: number; paying: number; nonPaying: number; notBilled: number }
  visits: VisitRow[]
}

export function createOpdApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async doctors(): Promise<DoctorOnDuty[]> {
      return (await client.get<DoctorOnDuty[]>(`${BASE}/doctors`)).data
    },
    async walkIn(body: WalkInRequest): Promise<WalkInResult> {
      return (await client.post<WalkInResult>(`${BASE}/walk-ins`, body)).data
    },
    async today(): Promise<TodayVisits> {
      return (await client.get<TodayVisits>(`${BASE}/visits/today`)).data
    },
  }
}

export type OpdApi = ReturnType<typeof createOpdApi>

/** The patient APIs the walk-in screen needs, to find or quick-register a patient. */
export interface QuickRegisterRequest {
  firstName: string
  lastName: string | null
  sexCode: string | null
  ageYears: number | null
  mobile: string
  language: string | null
  patientType: string | null
  privacyNotice: {
    signed: boolean
    signedBy: string | null
    guardianName: string | null
    guardianRelationshipCode: string | null
    noticeVersion: number | null
    photoConsent: boolean
    researchConsent: boolean
  }
}

export function createQuickRegisterApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    privacyNotice: () => fetchPrivacyNotice(client),
    async registerQuick(body: QuickRegisterRequest): Promise<{ id: number; pid: string }> {
      return (await client.post<{ id: number; pid: string }>('/api/v1/patients/quick', body)).data
    },
  }
}

export type QuickRegisterApi = ReturnType<typeof createQuickRegisterApi>

import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

const BASE = '/api/v1/treatment/plans'

export const FREQUENCIES = ['DAILY', 'ALTERNATE_DAYS', 'TWICE_A_WEEK'] as const
export type Frequency = (typeof FREQUENCIES)[number]
export type DayState = 'USED' | 'IN_PACKAGE' | 'SEPARATE' | 'NOT_USED'

export interface Names {
  nameEn: string
  nameSi: string | null
  nameTa: string | null
}

export interface PlanLineInput {
  therapyId: number
  fromDay: number
  toDay: number
  frequency: Frequency
  /** HH:mm */
  time: string
}

export interface PlanInput {
  startDate: string
  entitlementId: number | null
  lines: PlanLineInput[]
}

export interface PlanLine extends PlanLineInput {
  id: number
  therapyNameEn: string
  therapyNameSi: string | null
  therapyNameTa: string | null
}

export interface PlanVersion {
  version: number
  startDate: string
  entitlementId: number | null
  createdAt: string
  lines: PlanLine[]
}

export interface Plan {
  id: number
  admissionNo: string | null
  /** Newest first; the first one is in force. */
  versions: PlanVersion[]
  /** A forecast: a charge is sent when a session is completed. */
  comparison: {
    plannedDays: number
    separateDays: number
    days: { date: string; state: DayState }[]
  }
}

export interface PlanPackage extends Names {
  id: number
  entitlementNo: string
  sessionsTotal: number
  sessionsUsed: number
  validFrom: string
  validTo: string
}

export interface PlanTherapy extends Names {
  id: number
  durationMinutes: number
  roomType: string
  staffCount: number
}

export interface PatientPlans {
  pid: string
  patientName: string
  sexCode: string
  admissionNo: string | null
  packages: PlanPackage[]
  therapies: PlanTherapy[]
  plans: Plan[]
}

/** Patient numbers travel in the body, never in the URL. */
export function createTreatmentPlansApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async lookup(pid: string): Promise<PatientPlans> {
      return (await client.post<PatientPlans>(`${BASE}/lookup`, { pid })).data
    },
    /** `requestKey` is the same on every try of one new plan, so that it is made once. */
    async create(pid: string, requestKey: string, plan: PlanInput): Promise<void> {
      await client.post(BASE, { pid, requestKey, plan })
    },
    async change(id: number, version: number, plan: PlanInput): Promise<void> {
      await client.put(`${BASE}/${id}`, { version, plan })
    },
  }
}

export type TreatmentPlansApi = ReturnType<typeof createTreatmentPlansApi>

/** Paper prescriptions (AHMS-116); see docs/api/prescriptions.md. */
import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

const BASE = '/api/v1/prescriptions'

export interface TodayVisit {
  visitId: number
  visitNo: string
  tokenNo: string | null
  pid: string
  patientName: string
  doctorId: number
}

export interface PrescribingDoctor {
  doctorId: number
  name: string
  title: string | null
}

export interface Medicine {
  itemId: number
  code: string
  nameEn: string
  nameSi: string | null
  nameTa: string | null
  unit: string
  externalOnly: boolean
}

/** What the entry screen needs for today; also kept on the computer as the snapshot `prescriptionEntry`. */
export interface EntryData {
  date: string
  visits: TodayVisit[]
  doctors: PrescribingDoctor[]
  medicines: Medicine[]
  paperNos: string[]
}

export interface VisitLookup {
  pid: string
  patientName: string
  visits: { visitId: number; visitNo: string; date: string; doctorId: number }[]
}

export interface PrescriptionLine {
  itemId: number
  dose: string
  frequencyCode: string | null
  whenCode: string | null
  days: number
  qty: number
}

export interface PrescriptionRequest {
  entryKey: string
  visitId: number
  doctorId: number
  paperNo: string | null
  noPaperNumber: boolean
  checked: boolean
  lines: PrescriptionLine[]
}

export interface Saved {
  id: number
  rxNo: string
  paperNo: string | null
}

export interface QueuedPrescription {
  id: number
  rxNo: string
  tempNo: string | null
  paperNo: string | null
  pid: string
  patientName: string
  doctorId: number
  doctorName: string
  eventAt: string
  /** Whether a photo of the paper is kept yet. */
  hasPhoto: boolean
}

export interface QueuePage {
  items: QueuedPrescription[]
  page: number
  totalPages: number
}

export function createPrescriptionsApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async entryData(): Promise<EntryData> {
      return (await client.get<EntryData>(`${BASE}/entry-data`)).data
    },
    /** By the exact patient number only, sent in the body so that it stays out of URLs and logs. */
    async lookup(pid: string): Promise<VisitLookup> {
      return (await client.post<VisitLookup>(`${BASE}/visit-lookup`, { pid })).data
    },
    async enter(body: PrescriptionRequest): Promise<Saved> {
      return (await client.post<Saved>(BASE, body)).data
    },
    async queue(page: number): Promise<QueuePage> {
      return (await client.get<QueuePage>(`${BASE}/queue`, { params: { page } })).data
    },
    async enteredInError(id: number, reason: string): Promise<void> {
      await client.post(`${BASE}/${id}/entered-in-error`, { reason })
    },
    async addPhoto(id: number, file: File): Promise<void> {
      const body = new FormData()
      body.append('file', file)
      await client.post(`${BASE}/${id}/photo`, body)
    },
    /** A POST: it issues a short-lived link and records that it did. */
    async photoLink(id: number): Promise<{ url: string; expiresAt: string }> {
      return (await client.post<{ url: string; expiresAt: string }>(`${BASE}/${id}/photo/link`))
        .data
    },
  }
}

export type PrescriptionsApi = ReturnType<typeof createPrescriptionsApi>

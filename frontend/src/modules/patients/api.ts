import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

const BASE = '/api/v1/patients'

export interface PatientSummary {
  id: number
  pid: string
  name: string
  sexCode: string
  age: number
  mobile: string | null
  patientType: string
  status: string
}

export interface PatientPage {
  items: PatientSummary[]
  page: number
  size: number
  totalItems: number
  totalPages: number
}

export interface Allergy {
  substance: string
  allergyTypeCode: string | null
  severityCode: string | null
  reaction: string | null
}

export type AllergyStatus = 'NOT_RECORDED' | 'NONE_KNOWN' | 'RECORDED'

export interface EmergencyContact {
  name: string
  relationshipCode: string
  phone: string
}

export interface PatientDetails {
  id: number
  pid: string
  titleCode: string | null
  firstName: string
  lastName: string | null
  sexCode: string
  dateOfBirth: string
  dobEstimated: boolean
  age: number
  nic: string | null
  language: string
  patientType: string
  status: string
  allergyStatus: AllergyStatus
  allergies: Allergy[]
  mobile: string | null
  email: string | null
  address: string | null
  cityCode: string | null
  emergencyContact: EmergencyContact | null
  privacyNoticeSigned: boolean
  version: number
}

export interface PatientDocument {
  id: number
  name: string
  contentType: string
  sizeBytes: number
  uploadedAt: string
  uploadedBy: string
}

export interface PatientDocumentList {
  documents: {
    items: PatientDocument[]
    page: number
    size: number
    totalItems: number
    totalPages: number
  }
  maxSizeMb: number
}

export interface DocumentLink {
  url: string
  expiresAt: string
}

export interface SearchRequest {
  q: string
  patientType: string | null
  status: string | null
  page: number
}

export interface UpdateRequest {
  version: number
  mobile: string
  email: string | null
  address: string | null
  cityCode: string | null
  patientType: string
  emergencyContact: EmergencyContact | null
}

export function createPatientsApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    /** A POST, so that names and numbers are not put in a URL. */
    async search(body: SearchRequest): Promise<PatientPage> {
      return (await client.post<PatientPage>(`${BASE}/search`, body)).data
    },
    async get(id: number): Promise<PatientDetails> {
      return (await client.get<PatientDetails>(`${BASE}/${id}`)).data
    },
    async update(id: number, body: UpdateRequest): Promise<PatientDetails> {
      return (await client.put<PatientDetails>(`${BASE}/${id}`, body)).data
    },
    async noKnownAllergies(id: number): Promise<PatientDetails> {
      return (await client.post<PatientDetails>(`${BASE}/${id}/allergies/none-known`)).data
    },
    async recordAllergy(id: number, body: Allergy): Promise<PatientDetails> {
      return (await client.post<PatientDetails>(`${BASE}/${id}/allergies`, body)).data
    },
    async documents(id: number, page: number): Promise<PatientDocumentList> {
      return (
        await client.get<PatientDocumentList>(`${BASE}/${id}/documents`, { params: { page } })
      ).data
    },
    async uploadDocument(id: number, file: File): Promise<PatientDocument> {
      const body = new FormData()
      body.append('file', file)
      return (await client.post<PatientDocument>(`${BASE}/${id}/documents`, body)).data
    },
    /** A POST: it issues a short-lived link and records that it did. */
    async documentLink(id: number, documentId: number): Promise<DocumentLink> {
      return (await client.post<DocumentLink>(`${BASE}/${id}/documents/${documentId}/link`)).data
    },
  }
}

export type PatientsApi = ReturnType<typeof createPatientsApi>

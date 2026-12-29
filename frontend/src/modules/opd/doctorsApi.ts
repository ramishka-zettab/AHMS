import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

const BASE = '/api/v1/opd/doctor-profiles'

export interface DoctorProfile {
  id: number
  userId: number
  name: string
  registrationNumber: string
  title: string | null
  room: string | null
  genderCode: string | null
  active: boolean
  version: number
}

export interface DoctorUser {
  id: number
  name: string
}

export interface DoctorProfileRequest {
  /** Only when creating. */
  userId?: number
  registrationNumber: string
  title: string | null
  room: string | null
  genderCode: string | null
  active: boolean
  /** The one the profile was read with; only when changing. */
  version?: number
}

export function createDoctorsApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async list(): Promise<DoctorProfile[]> {
      return (await client.get<DoctorProfile[]>(BASE)).data
    },
    async users(): Promise<DoctorUser[]> {
      return (await client.get<DoctorUser[]>(`${BASE}/users`)).data
    },
    async create(body: DoctorProfileRequest): Promise<DoctorProfile> {
      return (await client.post<DoctorProfile>(BASE, body)).data
    },
    async update(id: number, body: DoctorProfileRequest): Promise<DoctorProfile> {
      return (await client.put<DoctorProfile>(`${BASE}/${id}`, body)).data
    },
  }
}

export type DoctorsApi = ReturnType<typeof createDoctorsApi>

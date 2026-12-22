import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { PreviewRequest, RegisterRequest } from './form'

const BASE = '/api/v1/patients'

export interface DuplicateMatch {
  pid: string
  firstName: string
  lastName: string | null
  score: number
  reasons: string[]
}

export interface Registration {
  id: number
  pid: string
  quickRegistered: boolean
}

export function createRegistrationApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    /** Saved patients who look like the one being typed in. Nothing is stored or merged. */
    async previewDuplicates(body: PreviewRequest): Promise<DuplicateMatch[]> {
      return (await client.post<DuplicateMatch[]>(`${BASE}/duplicates/preview`, body)).data
    },
    async register(body: RegisterRequest): Promise<Registration> {
      return (await client.post<Registration>(BASE, body)).data
    },
  }
}

export type RegistrationApi = ReturnType<typeof createRegistrationApi>

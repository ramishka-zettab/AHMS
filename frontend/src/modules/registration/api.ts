import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { PreviewRequest, RegisterRequest } from './form'

const BASE = '/api/v1/patients'
/** A dead line can leave a request open for minutes; after this it counts as no answer, and the wizard queues. */
const SAVE_TIMEOUT_MS = 15_000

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
      const options = { timeout: SAVE_TIMEOUT_MS }
      return (await client.post<Registration>(BASE, body, options)).data
    },
  }
}

export type RegistrationApi = ReturnType<typeof createRegistrationApi>

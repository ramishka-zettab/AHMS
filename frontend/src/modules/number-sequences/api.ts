import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { NumberPreview, NumberSequenceInfo } from './types'

const BASE = '/api/v1/admin/number-sequences'

export function createNumberSequencesApi(client: AxiosInstance = createAppHttpClient()) {
  const one = (docType: string) => `${BASE}/${encodeURIComponent(docType)}`
  return {
    async list(): Promise<NumberSequenceInfo[]> {
      return (await client.get<NumberSequenceInfo[]>(BASE)).data
    },
    /** Only the format can change; the reset rule and the counter are not editable. */
    async changeFormat(docType: string, format: string): Promise<NumberSequenceInfo> {
      return (await client.put<NumberSequenceInfo>(one(docType), { format })).data
    },
    /** The next number with this format, nothing saved or used. */
    async preview(docType: string, format: string): Promise<NumberPreview> {
      return (await client.post<NumberPreview>(`${one(docType)}/preview`, { format })).data
    },
  }
}

export type NumberSequencesApi = ReturnType<typeof createNumberSequencesApi>

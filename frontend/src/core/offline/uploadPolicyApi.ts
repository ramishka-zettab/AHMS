import { createAppHttpClient } from '../config'
import type { UploadPolicy } from './device'

/** `GET /api/v1/sync/upload-policy`: when to warn about waiting changes, and what their copies are sealed with. */
export async function fetchUploadPolicy(): Promise<UploadPolicy> {
  const client = createAppHttpClient()
  return (await client.get<UploadPolicy>('/api/v1/sync/upload-policy')).data
}

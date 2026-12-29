import { createAppHttpClient } from '../config'

/** `GET /api/v1/sync/upload-policy`: how long a change may wait before this computer warns. */
export async function fetchWarnAfterHours(): Promise<number> {
  const client = createAppHttpClient()
  return (await client.get<{ warnAfterHours: number }>('/api/v1/sync/upload-policy')).data
    .warnAfterHours
}

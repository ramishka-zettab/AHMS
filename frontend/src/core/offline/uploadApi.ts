import { useAuthStore } from '../auth/authStore'
import { apiBaseUrl } from '../config'
import { createHttpClient } from '../http/client'
import { readCredential } from './device'

/** `POST /api/v1/sync/upload` (docs/api/sync-upload.md). */
export interface UploadChange {
  seq: number
  idempotencyKey: string
  type: string
  eventAt: string
  enteredAt: string
  payload: unknown
  /** Who entered it. The server refuses the batch unless that is who uploads it. */
  enteredBy: string
}

export interface UploadResult {
  seq: number
  status: 'APPLIED' | 'REJECTED' | 'NOT_PROCESSED' | 'ERROR'
  code: string | null
  entityId: string | null
  replayed: boolean
}

export interface UploadResponse {
  results: UploadResult[]
}

/** A hanging request must not hold the upload lock of this computer for good. */
const UPLOAD_TIMEOUT_MS = 60_000

/** Who may upload now: signed in with a server session and not locked. Uploading keeps a session alive. */
export function sessionUserId(): string | null {
  const auth = useAuthStore()
  return auth.accessToken && !auth.locked && !auth.refused ? (auth.user?.id ?? null) : null
}

class NotTheAuthor extends Error {}

/**
 * Sends changes with the author's own session only: the server refuses a change uploaded by anyone else
 * (AHMS-260), also on the retry after a refresh. The computer's credential goes in a header, never in the body.
 */
export async function sendChanges(
  authorId: string,
  deviceId: string,
  changes: UploadChange[],
): Promise<UploadResponse> {
  const auth = useAuthStore()
  const credential = await readCredential()
  const token = () => (sessionUserId() === authorId ? auth.accessToken : null)
  const client = createHttpClient(apiBaseUrl, token, async () => {
    if (!token()) return null
    const renewed = await auth.refresh()
    return token() && renewed
  })
  client.interceptors.request.use((config) => {
    if (!token()) throw new NotTheAuthor()
    return config
  })
  const body = { deviceId, changes }
  const options = {
    timeout: UPLOAD_TIMEOUT_MS,
    headers: { 'X-Device-Credential': credential },
  }
  return (await client.post<UploadResponse>('/api/v1/sync/upload', body, options)).data
}

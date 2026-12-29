import { useAuthStore } from '../auth/authStore'
import { apiBaseUrl } from '../config'
import { createHttpClient } from '../http/client'
import type { PullPage } from './pull'

/** `POST /api/v1/sync/upload` (docs/api/sync-upload.md). */
export interface UploadChange {
  seq: number
  idempotencyKey: string
  type: string
  eventAt: string
  enteredAt: string
  payload: unknown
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

/** A hanging request must not hold a sync lock of this computer for good. */
const SYNC_TIMEOUT_MS = 60_000

/** Who may upload now: signed in with a server session and not locked. Uploading keeps a session alive. */
export function sessionUserId(): string | null {
  const auth = useAuthStore()
  return auth.accessToken && !auth.locked && !auth.refused ? (auth.user?.id ?? null) : null
}

class NotTheAuthor extends Error {}

/**
 * A client that carries this user's own token or nothing, also on the retry after a refresh: the server records an
 * upload under whoever sends it, and a pull gives what the sender may see into the open user's store.
 */
function clientFor(userId: string) {
  const auth = useAuthStore()
  const token = () => (sessionUserId() === userId ? auth.accessToken : null)
  const client = createHttpClient(apiBaseUrl, token, async () => {
    if (!token()) return null
    const renewed = await auth.refresh()
    return token() && renewed
  })
  client.interceptors.request.use((config) => {
    if (!token()) throw new NotTheAuthor()
    return config
  })
  return client
}

export async function sendChanges(
  authorId: string,
  deviceId: string,
  changes: UploadChange[],
): Promise<UploadResponse> {
  const body = { deviceId, changes }
  const options = { timeout: SYNC_TIMEOUT_MS }
  const client = clientFor(authorId)
  return (await client.post<UploadResponse>('/api/v1/sync/upload', body, options)).data
}

/** `GET /api/v1/sync/changes` (docs/api/sync-pull.md). */
export async function fetchChanges(
  userId: string,
  deviceId: string,
  since?: string,
): Promise<PullPage> {
  const options = { params: { deviceId, since }, timeout: SYNC_TIMEOUT_MS }
  return (await clientFor(userId).get<PullPage>('/api/v1/sync/changes', options)).data
}

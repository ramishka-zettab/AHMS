import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import { createConflictsApi } from './conflictsApi'

/** A computer as `GET /api/v1/devices` lists it (only the fields the status page shows). */
export interface SyncDevice {
  id: number
  shortName: string
  department: string
  wardMain: boolean
  status: 'ACTIVE' | 'REVOKED'
  lastUploadAt: string | null
  /** Silent for longer than `offline.upload_warning` or `offline.admin_alert`; the server decides. */
  warning: 'NONE' | 'WARNING' | 'ALERT'
}

export function createSyncStatusApi(client: AxiosInstance = createAppHttpClient()) {
  const conflicts = createConflictsApi(client)
  return {
    async devices(): Promise<SyncDevice[]> {
      return (await client.get<SyncDevice[]>('/api/v1/devices')).data
    },
    /** How many clashes wait for review. */
    async openClashes(): Promise<number> {
      return (await conflicts.list('OPEN', 0, 1)).totalItems
    },
  }
}

export type SyncStatusApi = ReturnType<typeof createSyncStatusApi>

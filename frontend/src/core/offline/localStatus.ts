import { reactive } from 'vue'
import { hasStore, transaction } from './db'
import { readDeviceRow } from './device'
import { listEntries, type EntryHeader } from './outbox'

/** What this computer holds for upload, as the header, the warning and the sync screen show it (AHMS-31). */
export const localStatus = reactive({
  registered: false,
  pending: 0,
  /** The oldest waiting change is at least `warnAfterHours` old. */
  overdue: false,
  warnAfterHours: null as number | null,
  lastUploadAt: null as string | null,
  /** Waiting and refused entries of every user, oldest first, without their content. */
  entries: [] as EntryHeader[],
})

const HOUR_MS = 3_600_000

export async function refreshLocalStatus(): Promise<void> {
  const row = hasStore() ? await transaction(['device'], 'readonly', readDeviceRow) : undefined
  const entries = row
    ? (await listEntries())
        .filter((entry) => entry.status !== 'UPLOADED')
        // eslint-disable-next-line @typescript-eslint/no-unused-vars
        .map(({ body, copy, ...header }) => header)
    : []
  const waiting = entries.filter((entry) => entry.status === 'PENDING')
  const hours = row?.warnAfterHours ?? null
  localStatus.registered = !!row
  localStatus.entries = entries
  localStatus.pending = waiting.length
  localStatus.warnAfterHours = hours
  localStatus.lastUploadAt = row?.lastUploadAt ?? null
  localStatus.overdue =
    hours !== null &&
    waiting.some((e) => e.savedAt && Date.now() - Date.parse(e.savedAt) >= hours * HOUR_MS)
}

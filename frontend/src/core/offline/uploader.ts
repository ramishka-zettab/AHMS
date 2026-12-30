import { reactive } from 'vue'
import { ApiRequestError } from '../http/apiError'
import { hasStore, transaction } from './db'
import { DEVICE_KEY, loadDevice, readDeviceRow } from './device'
import { countPending, listEntries, readEntry, settleEntry, type Entry } from './outbox'
import type { UploadChange, UploadResponse, UploadResult } from './uploadApi'
import { openUserId, vaultUsername } from './vault'

/** "Small parts" (Q3), well under the server's limit of 100. */
export const BATCH_SIZE = 25
export const RETRY_FIRST_MS = 5_000
const RETRY_MAX_MS = 5 * 60_000
/** One uploader per computer, also across tabs. */
const LOCK_NAME = 'ahms-upload'
/** These refusals mean this computer and the server disagree; the entry must not be treated as refused. */
const DISAGREEMENTS = ['SEQUENCE_ALREADY_USED', 'IDEMPOTENCY_KEY_REUSED']
/** Change types whose result id is the permanent number that replaces the payload's `tempNumber`. */
const RETURNS_PERMANENT_NUMBER = ['patient.register', 'pharmacy.prescription']
/** HTTP statuses that are worth another try, besides no answer and server errors. */
const RETRYABLE = [0, 408, 429]

export type UploaderStatus = 'idle' | 'uploading' | 'waiting' | 'attention'

/** For the sync screens (AHMS-31). */
export const uploadState = reactive({
  status: 'idle' as UploaderStatus,
  /** Username whose sign-in the queue waits for. */
  waitingFor: null as string | null,
  pending: 0,
  lastUploadAt: null as string | null,
})

/** How a round of uploading ended: go on, or why it stopped. */
type Outcome = 'more' | 'done' | 'retry' | 'attention' | 'signin' | 'waiting'

export interface UploaderOptions {
  send: (userId: string, deviceId: string, changes: UploadChange[]) => Promise<UploadResponse>
  /** The user with a server session and an unlocked screen, or null. */
  session: () => string | null
  online: () => boolean
  /** Called when any run ends, including one started by the retry timer. */
  drained?: () => void
}

/** `previousSeq` is the same author's entry before this one here: the server orders each author's changes by it. */
function toChange(entry: Entry, previousSeq: number): UploadChange {
  return {
    seq: entry.seq,
    previousSeq,
    idempotencyKey: entry.idempotencyKey,
    type: entry.type,
    eventAt: entry.eventAt,
    enteredAt: entry.createdAt,
    payload: JSON.parse(entry.payload!),
    enteredBy: entry.userId,
  }
}

function swapFor(entry: Entry, result: UploadResult) {
  if (!RETURNS_PERMANENT_NUMBER.includes(entry.type) || !result.entityId) return undefined
  const { tempNumber } = JSON.parse(entry.payload!) as { tempNumber?: unknown }
  return typeof tempNumber === 'string' ? { from: tempNumber, to: result.entityId } : undefined
}

/** Applies the answers in order, and says how to go on. */
async function settle(entries: Entry[], results: UploadResult[]): Promise<Outcome> {
  for (const entry of entries) {
    const result = results.find((r) => r.seq === entry.seq)
    if (result?.status === 'APPLIED') {
      await settleEntry(entry.seq, {
        status: 'UPLOADED',
        resultId: result.entityId ?? undefined,
        swap: swapFor(entry, result),
      })
    } else if (result?.status === 'REJECTED') {
      if (DISAGREEMENTS.includes(result.code ?? '')) return 'attention'
      await settleEntry(entry.seq, { status: 'REJECTED', code: result.code ?? 'UNKNOWN' })
    } else {
      return result?.code === 'SEQUENCE_GAP' ? 'attention' : 'retry'
    }
  }
  return 'more'
}

function failureOutcome(error: unknown): Outcome {
  if (!(error instanceof ApiRequestError)) return 'retry'
  if (error.status === 401) return 'signin'
  return RETRYABLE.includes(error.status) || error.status >= 500 ? 'retry' : 'attention'
}

const recordUploadTime = (at: string) =>
  transaction(['device'], 'readwrite', async (tx) => {
    const row = await readDeviceRow(tx)
    if (row) tx.objectStore('device').put({ ...row, lastUploadAt: at }, DEVICE_KEY)
  })

export function createUploader({ send, session, online, drained }: UploaderOptions) {
  let queued: Promise<void> | null = null
  let latest: Promise<void> = Promise.resolve()
  let timer: ReturnType<typeof setTimeout> | undefined
  let delay = RETRY_FIRST_MS

  /** Sends the signed-in user's oldest waiting entries, whatever other users still have waiting. */
  async function round(): Promise<Outcome> {
    const device = await loadDevice()
    if (!device) return 'done'
    const all = await listEntries()
    const waiting = all.filter((e) => e.status === 'PENDING')
    uploadState.pending = waiting.length
    uploadState.waitingFor = null
    const userId = session()
    const first = waiting[0]
    if (!first || !userId || !online() || openUserId.value !== userId) return 'done'
    const batch = waiting.filter((e) => e.userId === userId).slice(0, BATCH_SIZE)
    if (!batch.length) {
      uploadState.waitingFor = await vaultUsername(first.userId)
      return 'waiting'
    }
    let entries: Entry[]
    try {
      entries = await Promise.all(batch.map(readEntry))
    } catch {
      return openUserId.value === userId ? 'attention' : 'done'
    }
    // Entries are listed oldest first and are never deleted, so the author's previous one is the last before it.
    const mine = all.filter((e) => e.userId === userId).map((e) => e.seq)
    const changes = entries.map((e) => toChange(e, mine[mine.indexOf(e.seq) - 1] ?? 0))
    if (session() !== userId) return 'done'
    uploadState.status = 'uploading'
    let response: UploadResponse
    try {
      response = await send(userId, device.shortName, changes)
    } catch (error) {
      const outcome = failureOutcome(error)
      // Still signed in after a 401: the renewal got no answer, it was not refused.
      return outcome === 'signin' && session() === userId ? 'retry' : outcome
    }
    // Locked or signed out meanwhile: the key is gone. The server answers the same when sent again.
    if (openUserId.value !== userId) return 'done'
    const outcome = await settle(entries, response.results)
    if (outcome === 'more') {
      uploadState.lastUploadAt = new Date().toISOString()
      await recordUploadTime(uploadState.lastUploadAt)
    }
    return outcome
  }

  async function drain() {
    clearTimeout(timer)
    let outcome: Outcome
    try {
      do outcome = await round()
      while (outcome === 'more')
    } catch {
      // Nothing is logged: an error here may carry what was being saved.
      outcome = openUserId.value ? 'retry' : 'done'
    }
    uploadState.status =
      outcome === 'attention' ? 'attention' : outcome === 'waiting' ? 'waiting' : 'idle'
    uploadState.pending = await countPending().catch(() => uploadState.pending)
    if (outcome === 'retry') {
      timer = setTimeout(() => void run(), delay)
      delay = Math.min(delay * 2, RETRY_MAX_MS)
    } else {
      delay = RETRY_FIRST_MS
    }
    drained?.()
  }

  /** Uploads what can be uploaded. A call during a run queues one more, so a new entry is not missed. */
  function run(): Promise<void> {
    if (!hasStore()) return Promise.resolve()
    queued ??= latest = navigator.locks.request(LOCK_NAME, () => {
      queued = null
      return drain()
    }) as Promise<void>
    return queued
  }

  return {
    run,
    /** Resolves when the latest run has ended. */
    settled: () => latest,
    stop: () => clearTimeout(timer),
  }
}

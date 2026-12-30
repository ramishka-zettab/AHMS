import { reactive } from 'vue'
import { ApiRequestError } from '../http/apiError'
import { hasStore, transaction } from './db'
import { DEVICE_KEY, loadDevice, readDeviceRow, type DeviceRow } from './device'
import {
  countPending,
  listEntries,
  noteEntry,
  previousSeqOf,
  readEntry,
  reopenEntry,
  sealWaiting,
  settleEntry,
  settleUnread,
  type Entry,
  type EntryRow,
} from './outbox'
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
const HOUR_MS = 3_600_000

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
/** When the parts of a run end differently, the first of these is the run's outcome. */
const PRIORITY: Outcome[] = ['signin', 'retry', 'attention', 'waiting', 'done']
const worst = (...outcomes: Outcome[]) => PRIORITY.find((o) => outcomes.includes(o)) ?? 'done'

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

const applied = (entry: Entry, result: UploadResult) =>
  settleEntry(entry.seq, {
    status: 'UPLOADED',
    resultId: result.entityId ?? undefined,
    swap: swapFor(entry, result),
  })

/** Applies the answers in order, and says how to go on. */
async function settle(entries: Entry[], results: UploadResult[]): Promise<Outcome> {
  for (const entry of entries) {
    const result = results.find((r) => r.seq === entry.seq)
    if (result?.status === 'APPLIED') {
      await applied(entry, result)
    } else if (result?.status === 'REJECTED') {
      if (DISAGREEMENTS.includes(result.code ?? '')) return 'attention'
      await settleEntry(entry.seq, { status: 'REJECTED', code: result.code ?? 'UNKNOWN' })
    } else {
      // HELD is not final: the entry stays, and is sent again like one that was not tried.
      if (result?.status === 'HELD') await noteEntry(entry.seq, { held: true })
      return result?.code === 'SEQUENCE_GAP' ? 'attention' : 'retry'
    }
  }
  return 'more'
}

/**
 * The entries whose copies this user may send now: another user's that has waited long enough (or is held already,
 * to learn what was decided), and their own that they can no longer read.
 */
function copiesDue(rows: EntryRow[], userId: string, { reviewAfterHours }: DeviceRow) {
  const stuck = ({ savedAt }: EntryRow) =>
    reviewAfterHours !== undefined &&
    !!savedAt &&
    Date.now() - Date.parse(savedAt) >= reviewAfterHours * HOUR_MS
  return rows.filter(
    (r) =>
      r.status === 'PENDING' && r.copy && (r.userId === userId ? r.handOver : r.held || stuck(r)),
  )
}

/** Records what the server said about one copy. False: this author's later copies cannot go now. */
async function settleCopy(
  entry: EntryRow,
  own: boolean,
  result: UploadResult | undefined,
): Promise<{ goOn: boolean; outcome: Outcome }> {
  const next = { goOn: true, outcome: 'done' as Outcome }
  const stop = (outcome: Outcome) => ({ goOn: false, outcome })
  switch (result?.status) {
    case 'HELD':
      await noteEntry(entry.seq, { held: true, unopenable: false })
      return next
    case 'APPLIED':
      // Only the author is told the record's number, so theirs still has to be taken in when they are back.
      await settleUnread(entry.seq, {
        status: 'UPLOADED',
        ...(!entry.handOver && { takeIn: true }),
      })
      return next
    case 'REJECTED':
      if (DISAGREEMENTS.includes(result.code ?? '')) return stop('attention')
      await settleUnread(entry.seq, { status: 'REJECTED', code: result.code ?? 'UNKNOWN' })
      return next
    case 'NOT_PROCESSED':
      if (result.code === 'CANNOT_OPEN') {
        await noteEntry(entry.seq, { unopenable: true })
        return stop('attention')
      }
      // A colleague's entry from before copies were made can be in front: theirs to send, nothing to report.
      return stop(own && result.code === 'SEQUENCE_GAP' ? 'attention' : 'done')
    default:
      return stop('retry')
  }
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

  /**
   * Sends the copies that are due, one to a request: oldest first for each author, so that the server can follow
   * their numbers, and so that one it cannot take holds back nothing else.
   */
  async function sendCopies(userId: string, device: DeviceRow): Promise<Outcome> {
    if (!device.recoveryKey) return 'done'
    let outcome: Outcome = 'done'
    const stopped = new Set<string>()
    for (const entry of copiesDue(await listEntries(), userId, device)) {
      if (stopped.has(entry.userId)) continue
      if (session() !== userId || openUserId.value !== userId) break
      const { seq, idempotencyKey, userId: enteredBy, copy } = entry
      uploadState.status = 'uploading'
      let response: UploadResponse
      try {
        // Nothing but what names the entry and the copy: the sender must not pass on what it says.
        response = await send(userId, device.shortName, [
          { seq, idempotencyKey, enteredBy, sealed: copy },
        ])
      } catch (error) {
        const failed = failureOutcome(error)
        if (failed === 'signin') return session() === userId ? 'retry' : 'signin'
        if (failed === 'retry') return 'retry'
        outcome = worst(outcome, failed)
        stopped.add(enteredBy)
        continue
      }
      const result = response.results.find((r) => r.seq === seq)
      const settled = await settleCopy(entry, enteredBy === userId, result)
      outcome = worst(outcome, settled.outcome)
      if (!settled.goOn) stopped.add(enteredBy)
    }
    return outcome
  }

  /**
   * Sends readably again the user's entries that were settled while someone else was signed in, to get the record's
   * number. The server answers with what it settled, and applies nothing twice.
   */
  async function takeAnswersIn(userId: string, deviceId: string): Promise<Outcome> {
    const rows = await listEntries()
    for (const row of rows.filter((r) => r.takeIn && r.userId === userId)) {
      if (session() !== userId || openUserId.value !== userId) break
      // Unreadable after its password was forgotten: there is nothing left to do with the answer.
      const entry = await readEntry(row).catch(() => null)
      if (!entry) continue
      let response: UploadResponse
      try {
        response = await send(userId, deviceId, [toChange(entry, previousSeqOf(rows, row))])
      } catch (error) {
        return failureOutcome(error) === 'attention' ? 'attention' : 'retry'
      }
      if (openUserId.value !== userId) break
      const result = response.results.find((r) => r.seq === row.seq)
      if (result?.status === 'APPLIED') {
        await applied(entry, result)
      } else if (result?.status === 'REJECTED') {
        // Other content was approved under this key: what was saved here is not on the server after all.
        if (DISAGREEMENTS.includes(result.code ?? '')) await reopenEntry(row.seq)
        else await settleEntry(row.seq, { status: 'REJECTED', code: result.code ?? 'UNKNOWN' })
      } else {
        return 'retry'
      }
    }
    return 'done'
  }

  /** What has to go before the signed-in user's own waiting entries. */
  async function sendOthers(): Promise<Outcome> {
    if (openUserId.value) await sealWaiting().catch(() => {}) // a copy missing is no reason to stop uploading
    await loadDevice()
    const device = await transaction(['device'], 'readonly', readDeviceRow)
    const userId = session()
    if (!device || !userId || !online() || openUserId.value !== userId) return 'done'
    const answers = await takeAnswersIn(userId, device.shortName)
    return worst(answers, await sendCopies(userId, device))
  }

  /** Sends the signed-in user's oldest waiting entries, whatever other users still have waiting. */
  async function round(): Promise<Outcome> {
    const device = await loadDevice()
    if (!device) return 'done'
    const all = await listEntries()
    const waiting = all.filter((e) => e.status === 'PENDING')
    uploadState.pending = waiting.length
    uploadState.waitingFor = null
    const userId = session()
    if (!waiting.length || !userId || !online() || openUserId.value !== userId) return 'done'
    const batch = waiting.filter((e) => e.userId === userId && !e.handOver).slice(0, BATCH_SIZE)
    if (!batch.length) {
      const other = waiting.find((e) => e.userId !== userId && !e.held)
      if (!other) return 'done'
      uploadState.waitingFor = await vaultUsername(other.userId)
      return 'waiting'
    }
    let entries: Entry[]
    try {
      entries = await Promise.all(batch.map(readEntry))
    } catch {
      return openUserId.value === userId ? 'attention' : 'done'
    }
    const changes = entries.map((e) => toChange(e, previousSeqOf(all, e)))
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
      const first = await sendOthers()
      if (first === 'signin') outcome = first
      else {
        do outcome = await round()
        while (outcome === 'more')
        outcome = worst(first, outcome)
      }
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

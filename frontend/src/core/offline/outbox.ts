import { ref } from 'vue'
import { decryptJson, encryptJson, type Sealed } from './crypto'
import { request, transaction } from './db'
import { DEVICE_KEY, readDeviceRow } from './device'
import { prepareSwap, writeSwap } from './localStore'
import { assertCurrentKey, requireVault } from './vault'

/**
 * Changes waiting to be uploaded (AHMS-156), numbered without gaps in the order they were made, because the server
 * applies each computer's changes in that order and stops at a missing number.
 */
export type EntryStatus = 'PENDING' | 'UPLOADED' | 'REJECTED'

/** What can be read without a key. */
export interface EntryHeader {
  seq: number
  idempotencyKey: string
  userId: string
  status: EntryStatus
  /** Why the server refused it. */
  code?: string
  /** When it was saved here, readable without a key for the overdue warning (AHMS-31). */
  savedAt?: string
}
interface EntryRow extends EntryHeader {
  body: Sealed
}
interface EntryBody {
  entity: string
  type: string
  /** JSON text, never changed: the server compares its hash when a change is sent again. Dropped once uploaded. */
  payload?: string
  createdAt: string
  eventAt: string
  resultId?: string
}
export type Entry = EntryHeader & EntryBody

export interface NewEntry {
  entity: string
  type: string
  payload: unknown
  /** When it happened, if not now. */
  eventAt?: string
}

const place = (h: EntryHeader) => ['outbox', h.seq, h.idempotencyKey, h.userId]

/** Goes up with every entry this tab adds, so the shown count does not wait for the uploader. */
export const addedEntries = ref(0)

let adding: Promise<unknown> = Promise.resolve()

/** Resolves only once the entry is on disk. */
export function addEntry(entry: NewEntry): Promise<Entry> {
  // One add at a time in this tab; the check on `lastSeq` below covers other tabs.
  const added = adding.then(() => append(entry))
  adding = added.catch(() => {})
  return added
}

async function append(entry: NewEntry): Promise<Entry> {
  const { userId, key, keyId } = requireVault()
  const createdAt = new Date().toISOString()
  const body: EntryBody = {
    entity: entry.entity,
    type: entry.type,
    payload: JSON.stringify(entry.payload),
    createdAt,
    eventAt: entry.eventAt ?? createdAt,
  }
  const idempotencyKey = crypto.randomUUID()
  for (;;) {
    const before = await transaction(['device'], 'readonly', readDeviceRow)
    if (!before) throw new Error('This computer is not set up')
    const header: EntryHeader = {
      seq: before.lastSeq + 1,
      idempotencyKey,
      userId,
      status: 'PENDING',
      savedAt: createdAt,
    }
    // Encrypted before the transaction opens, so the number is checked again inside it.
    const sealed = await encryptJson(key, body, place(header))
    const written = await transaction(['device', 'outbox', 'vaults'], 'readwrite', async (tx) => {
      await assertCurrentKey(tx, userId, keyId)
      const row = await readDeviceRow(tx)
      if (row?.lastSeq !== before.lastSeq) return false
      tx.objectStore('device').put({ ...row, lastSeq: header.seq }, DEVICE_KEY)
      tx.objectStore('outbox').add({ ...header, body: sealed } satisfies EntryRow)
      return true
    })
    if (written) {
      addedEntries.value += 1
      return { ...header, ...body }
    }
  }
}

/** Every entry of every user, oldest first. */
export async function listEntries(): Promise<EntryRow[]> {
  return transaction(
    ['outbox'],
    'readonly',
    (tx) => request(tx.objectStore('outbox').getAll()) as Promise<EntryRow[]>,
  )
}

export async function countPending(userId?: string): Promise<number> {
  const rows = await listEntries()
  return rows.filter((r) => r.status === 'PENDING' && (!userId || r.userId === userId)).length
}

/** Decrypts an entry of the open user. */
export async function readEntry({ body, ...header }: EntryRow): Promise<Entry> {
  const { key } = requireVault()
  return { ...header, ...(await decryptJson<EntryBody>(key, body, place(header))) }
}

export type Settlement =
  | { status: 'UPLOADED'; resultId?: string; swap?: { from: string; to: string } }
  | { status: 'REJECTED'; code: string }

/** Records the server's final answer. An entry that is no longer PENDING is left as it is. */
export async function settleEntry(seq: number, settlement: Settlement): Promise<void> {
  const { key } = requireVault()
  for (;;) {
    const row = await transaction(
      ['outbox'],
      'readonly',
      (tx) => request(tx.objectStore('outbox').get(seq)) as Promise<EntryRow | undefined>,
    )
    if (!row || row.status !== 'PENDING') return
    let next: EntryRow = row
    let swap: Awaited<ReturnType<typeof prepareSwap>> = []
    if (settlement.status === 'UPLOADED') {
      const { body, ...header } = row
      const content = await decryptJson<EntryBody>(key, body, place(header))
      delete content.payload
      const sealed = await encryptJson(
        key,
        { ...content, resultId: settlement.resultId },
        place(header),
      )
      next = { ...header, status: 'UPLOADED', body: sealed }
      if (settlement.swap) swap = await prepareSwap(settlement.swap.from, settlement.swap.to)
    } else {
      next = { ...row, status: 'REJECTED', code: settlement.code }
    }
    const written = await transaction(['outbox', 'records'], 'readwrite', async (tx) => {
      if (!(await writeSwap(tx, swap))) return false // a record changed meanwhile: read it again
      tx.objectStore('outbox').put(next)
      return true
    })
    if (written) return
  }
}

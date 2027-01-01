import { ref } from 'vue'
import { decryptJson, encryptJson, type Sealed } from './crypto'
import { request, transaction } from './db'
import { DEVICE_KEY, readDeviceRow } from './device'
import { prepareSwap, writeSwap } from './localStore'
import { sealCopy, type RecoveryKey, type SealedCopy } from './sealedCopy'
import { assertCurrentKey, openUserId, requireVault } from './vault'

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
  /** The entry as only the server can open it (AHMS-273), sealed once and dropped when the server settles it. */
  copy?: SealedCopy
  /** The server holds the copy for review. Not final: the author still uploads the entry. */
  held?: boolean
  /** The server could not open the copy. Kept and offered again, or replaced once there is another key. */
  unopenable?: boolean
  /** Its author forgot the password it was saved with: only the copy can go. */
  handOver?: boolean
  /** Settled while someone else was signed in: the author still has the server's answer to take in. */
  takeIn?: boolean
  /** Refused, and its author has said that they saw it. */
  seen?: boolean
}
export interface EntryRow extends EntryHeader {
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

/** The same user's entry before this one on this computer, 0 for none. Entries are never deleted. */
export const previousSeqOf = (rows: readonly EntryHeader[], { userId, seq }: EntryHeader) =>
  rows.reduce((last, r) => (r.userId === userId && r.seq < seq && r.seq > last ? r.seq : last), 0)

/** Undefined when it cannot be made: saving never fails for want of a copy. */
async function seal(
  recoveryKey: RecoveryKey,
  deviceId: string,
  header: EntryHeader,
  body: EntryBody,
  previousSeq: number,
): Promise<SealedCopy | undefined> {
  const { seq, idempotencyKey, userId: authorId } = header
  if (body.payload === undefined) return undefined
  try {
    return await sealCopy(
      recoveryKey,
      { deviceId, seq, idempotencyKey, authorId },
      {
        type: body.type,
        payload: body.payload,
        eventAt: body.eventAt,
        enteredAt: body.createdAt,
        previousSeq,
      },
    )
  } catch {
    return undefined
  }
}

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
    // Encrypted before the transaction opens, so the number is checked again inside it. That also settles which
    // entry is this user's previous one: another one would have taken the number.
    const copy =
      before.recoveryKey &&
      (await seal(
        before.recoveryKey,
        before.shortName,
        header,
        body,
        previousSeqOf(await listEntries(), header),
      ))
    if (copy) header.copy = copy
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

/** The user's waiting entries that they can still send themselves. */
export async function countUnsent(userId: string): Promise<number> {
  const rows = await listEntries()
  return rows.filter((r) => r.status === 'PENDING' && r.userId === userId && !r.handOver).length
}

/** Decrypts an entry of the open user. */
export async function readEntry({ body, ...header }: EntryRow): Promise<Entry> {
  const { key } = requireVault()
  return { ...header, ...(await decryptJson<EntryBody>(key, body, place(header))) }
}

/** The signed-in user's own waiting entries of one type, in the order they were made. */
export async function waitingEntries<T>(type: string): Promise<{ payload: T; eventAt: string }[]> {
  const rows = (await listEntries()).filter(
    // One handed over for approval was saved under a password its author has forgotten, and cannot be read.
    (r) => r.status === 'PENDING' && r.userId === openUserId.value && !r.handOver,
  )
  const entries = await Promise.all(rows.map(readEntry))
  return entries
    .filter((e) => e.type === type)
    .map((e) => ({ payload: JSON.parse(e.payload!) as T, eventAt: e.eventAt }))
}

/** The signed-in user's own refused entries of these types that they have not yet seen, oldest first. */
export async function refusedEntries(types: readonly string[]): Promise<Entry[]> {
  const rows = (await listEntries()).filter(
    (r) => r.status === 'REJECTED' && r.userId === openUserId.value && !r.seen,
  )
  // One saved under a password its author has forgotten cannot be read, and is left to the sync screen.
  const entries = await Promise.all(rows.map((row) => readEntry(row).catch(() => null)))
  return entries.filter((entry) => entry !== null && types.includes(entry.type)) as Entry[]
}

type Flags = Pick<EntryHeader, 'held' | 'unopenable' | 'handOver' | 'seen'>

/** Changes one row as it is in the store now. */
async function updateRow(seq: number, change: (row: EntryRow) => EntryRow): Promise<void> {
  await transaction(['outbox'], 'readwrite', async (tx) => {
    const outbox = tx.objectStore('outbox')
    const row = (await request(outbox.get(seq))) as EntryRow | undefined
    if (row) outbox.put(change(row))
  })
}

export const noteEntry = (seq: number, flags: Flags) =>
  updateRow(seq, (row) => ({ ...row, ...flags }))

/** The row once the server has settled it: nothing is left to send or to hold for review. */
function settled({ copy, held, unopenable, takeIn, ...row }: EntryRow) {
  void [copy, held, unopenable, takeIn]
  return row
}

export type Answer = { status: 'UPLOADED'; takeIn?: boolean } | { status: 'REJECTED'; code: string }

/**
 * Records the server's answer for an entry this session cannot read: another user's, or one saved under a forgotten
 * password. Its content stays as it was.
 */
export const settleUnread = (seq: number, answer: Answer) =>
  updateRow(seq, (row) => (row.status === 'PENDING' ? { ...settled(row), ...answer } : row))

/** Puts an entry back to waiting: what the server settled under its key is not what was saved here. */
export const reopenEntry = (seq: number) =>
  updateRow(seq, (row) => ({ ...settled(row), status: 'PENDING' }))

/**
 * Makes the copies the open user's waiting entries lack: saved before there was a key, or with a key the server no
 * longer opens. A copy the server may hold is never made again, as each new one is another row to review.
 */
export async function sealWaiting(): Promise<void> {
  const { userId } = requireVault()
  const device = await transaction(['device'], 'readonly', readDeviceRow)
  const recoveryKey = device?.recoveryKey
  if (!recoveryKey) return
  const rows = await listEntries()
  for (const row of rows) {
    if (row.status !== 'PENDING' || row.userId !== userId || row.handOver) continue
    if (row.copy && !(row.unopenable && row.copy.keyId !== recoveryKey.id)) continue
    const entry = await readEntry(row).catch(() => null)
    if (!entry) continue
    const previous = previousSeqOf(rows, row)
    const copy = await seal(recoveryKey, device.shortName, row, entry, previous)
    if (copy) {
      await updateRow(row.seq, ({ unopenable, ...now }) => {
        void unopenable
        return now.status === 'PENDING' ? { ...now, copy } : now
      })
    }
  }
}

export type Settlement =
  | { status: 'UPLOADED'; resultId?: string; swap?: { from: string; to: string } }
  | { status: 'REJECTED'; code: string }

/**
 * Records the server's final answer. An entry that is no longer waiting for one is left as it is: only a PENDING
 * entry, or one whose answer its author has yet to take in, is changed.
 */
export async function settleEntry(seq: number, settlement: Settlement): Promise<void> {
  const { key } = requireVault()
  for (;;) {
    const row = await transaction(
      ['outbox'],
      'readonly',
      (tx) => request(tx.objectStore('outbox').get(seq)) as Promise<EntryRow | undefined>,
    )
    if (!row || (row.status !== 'PENDING' && !row.takeIn)) return
    let next: EntryRow = settled(row)
    let swap: Awaited<ReturnType<typeof prepareSwap>> = []
    if (settlement.status === 'UPLOADED') {
      const { body, ...header } = next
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
      next = { ...next, status: 'REJECTED', code: settlement.code }
    }
    const written = await transaction(['outbox', 'records'], 'readwrite', async (tx) => {
      if (!(await writeSwap(tx, swap))) return false // a record changed meanwhile: read it again
      tx.objectStore('outbox').put(next)
      return true
    })
    if (written) return
  }
}

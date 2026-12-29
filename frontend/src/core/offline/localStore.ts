import { decryptJson, encryptJson, type Sealed } from './crypto'
import { request, transaction } from './db'
import { assertCurrentKey, requireVault } from './vault'

/**
 * The open user's records, encrypted. Entity and id are stored readable, so they must be record ids, never names
 * or phone numbers.
 */
interface RecordRow {
  userId: string
  entity: string
  id: string
  body: Sealed
  /** Only on records pulled from the server: when they last changed there. Readable, to prune without the key. */
  changedAt?: string
}

const place = (userId: string, entity: string, id: string) => ['records', userId, entity, id]
const ofUser = (userId: string) => IDBKeyRange.bound([userId], [userId, []])

export async function putRecord(entity: string, id: string, value: unknown): Promise<void> {
  const { userId, key, keyId } = requireVault()
  const body = await encryptJson(key, value, place(userId, entity, id))
  await transaction(['records', 'vaults'], 'readwrite', async (tx) => {
    await assertCurrentKey(tx, userId, keyId)
    tx.objectStore('records').put({ userId, entity, id, body } satisfies RecordRow)
  })
}

export async function getRecord<T>(entity: string, id: string): Promise<T | undefined> {
  const { userId, key } = requireVault()
  const row = await transaction(
    ['records'],
    'readonly',
    (tx) =>
      request(tx.objectStore('records').get([userId, entity, id])) as Promise<
        RecordRow | undefined
      >,
  )
  return row && decryptJson<T>(key, row.body, place(userId, entity, id))
}

const rowsOf = (range: IDBKeyRange) =>
  transaction(
    ['records'],
    'readonly',
    (tx) => request(tx.objectStore('records').getAll(range)) as Promise<RecordRow[]>,
  )

export async function listRecords<T>(entity: string): Promise<{ id: string; value: T }[]> {
  const { userId, key } = requireVault()
  const rows = await rowsOf(IDBKeyRange.bound([userId, entity], [userId, entity, []]))
  return Promise.all(
    rows.map(async (row) => ({
      id: row.id,
      value: await decryptJson<T>(key, row.body, place(userId, entity, row.id)),
    })),
  )
}

export async function removeRecord(entity: string, id: string): Promise<void> {
  const { userId } = requireVault()
  await transaction(['records'], 'readwrite', (tx) => {
    tx.objectStore('records').delete([userId, entity, id])
  })
}

/** `value` with every string that equals `from` replaced; field names and longer texts stay. */
function swapped(value: unknown, from: string, to: string): unknown {
  if (value === from) return to
  if (Array.isArray(value)) return value.map((item) => swapped(item, from, to))
  if (typeof value !== 'object' || value === null) return value
  return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, swapped(v, from, to)]))
}

/** A changed record, ready to write, and what the row looked like when it was read. */
interface Rewrite {
  row: RecordRow
  readIv: string
}

/** Encrypts the changed records ahead of the transaction that writes them. */
export async function prepareSwap(from: string, to: string): Promise<Rewrite[]> {
  const { userId, key } = requireVault()
  const rewrites: Rewrite[] = []
  for (const row of await rowsOf(ofUser(userId))) {
    const at = place(userId, row.entity, row.id)
    const value = await decryptJson(key, row.body, at)
    const next = swapped(value, from, to)
    if (JSON.stringify(next) === JSON.stringify(value)) continue
    rewrites.push({
      row: { ...row, body: await encryptJson(key, next, at) },
      readIv: row.body.iv.join(),
    })
  }
  return rewrites
}

/** Inside a transaction on `records`. Writes nothing and says false when a record changed since it was read. */
export async function writeSwap(tx: IDBTransaction, rewrites: Rewrite[]): Promise<boolean> {
  const records = tx.objectStore('records')
  for (const { row, readIv } of rewrites) {
    const now = (await request(records.get([row.userId, row.entity, row.id]))) as
      RecordRow | undefined
    if (now?.body.iv.join() !== readIv) return false
  }
  for (const { row } of rewrites) records.put(row)
  return true
}

/** Replaces an exact value, such as a temporary number, in all of the open user's records. */
export async function swapValue(from: string, to: string): Promise<void> {
  let written = false
  while (!written) {
    const rewrites = await prepareSwap(from, to)
    written = await transaction(['records'], 'readwrite', (tx) => writeSwap(tx, rewrites))
  }
}

/** What one pulled page puts in the store. Values with `changedAt` came from the server's change feed. */
export interface Pulled {
  records: { entity: string; id: string; value: unknown; changedAt?: string }[]
  /** Drop every change-feed record first. */
  reset: boolean
  /** Drop change-feed records last changed before this; null drops none. */
  dropBefore: string | null
}

/** Writes a page in one transaction, so the cursor stored with it never runs ahead of the records. */
export async function applyPulled({ records, reset, dropBefore }: Pulled): Promise<void> {
  const { userId, key, keyId } = requireVault()
  const rows = await Promise.all(
    records.map(async ({ entity, id, value, changedAt }): Promise<RecordRow> => {
      const body = await encryptJson(key, value, place(userId, entity, id))
      return { userId, entity, id, body, ...(changedAt && { changedAt }) }
    }),
  )
  await transaction(['records', 'vaults'], 'readwrite', async (tx) => {
    await assertCurrentKey(tx, userId, keyId)
    const store = tx.objectStore('records')
    if (reset || dropBefore) {
      const limit = reset ? Infinity : Date.parse(dropBefore!)
      const held = (await request(store.getAll(ofUser(userId)))) as RecordRow[]
      for (const row of held) {
        if (row.changedAt && Date.parse(row.changedAt) < limit) {
          store.delete([userId, row.entity, row.id])
        }
      }
    }
    for (const row of rows) store.put(row)
  })
}

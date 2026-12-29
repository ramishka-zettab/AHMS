/** The IndexedDB database of the local store (AHMS-156). See the design spec for what each store holds. */
export const DB_NAME = 'ahms-offline'
const DB_VERSION = 1
export const STORES = ['device', 'vaults', 'outbox', 'records', 'counters'] as const
export type StoreName = (typeof STORES)[number]

/** False where the browser has no IndexedDB: such a computer can never be set up for offline work. */
export const hasStore = () => typeof indexedDB !== 'undefined'

let opening: Promise<IDBDatabase> | null = null

export function openDb(): Promise<IDBDatabase> {
  opening ??= new Promise<IDBDatabase>((resolve, reject) => {
    const open = indexedDB.open(DB_NAME, DB_VERSION)
    open.onupgradeneeded = () => {
      const db = open.result
      db.createObjectStore('device')
      db.createObjectStore('vaults', { keyPath: 'userId' })
      db.createObjectStore('outbox', { keyPath: 'seq' })
      db.createObjectStore('records', { keyPath: ['userId', 'entity', 'id'] })
      db.createObjectStore('counters')
    }
    open.onsuccess = () => {
      // Another tab with a newer app must not be blocked by this one.
      open.result.onversionchange = () => void closeDb()
      resolve(open.result)
    }
    open.onerror = () => reject(open.error)
  }).catch((error: unknown) => {
    opening = null
    throw error
  })
  return opening
}

export async function closeDb(): Promise<void> {
  const current = opening
  opening = null
  if (current) (await current.catch(() => null))?.close()
}

export function request<T>(pending: IDBRequest<T>): Promise<T> {
  return new Promise((resolve, reject) => {
    pending.onsuccess = () => resolve(pending.result)
    pending.onerror = () => reject(pending.error)
  })
}

/**
 * Runs `body` in one transaction and resolves only once the browser has completed it. Writes are `strict`:
 * completed means on disk, not merely handed to the operating system. `body` may await only requests of this
 * transaction: IndexedDB closes a transaction that waits for anything else, so encrypt before calling.
 */
export async function transaction<T>(
  stores: readonly StoreName[],
  mode: 'readonly' | 'readwrite',
  body: (tx: IDBTransaction) => T | Promise<T>,
): Promise<T> {
  const db = await openDb()
  const tx = db.transaction(
    [...stores],
    mode,
    mode === 'readwrite' ? { durability: 'strict' } : undefined,
  )
  const done = new Promise<void>((resolve, reject) => {
    tx.oncomplete = () => resolve()
    tx.onabort = () => reject(tx.error ?? new Error('The local store did not save'))
  })
  done.catch(() => {}) // awaited below; a body that fails first must not leave this unhandled
  let result: T
  try {
    result = await body(tx)
  } catch (error) {
    try {
      tx.abort()
    } catch {
      // Already aborted by the browser.
    }
    throw error
  }
  await done
  return result
}

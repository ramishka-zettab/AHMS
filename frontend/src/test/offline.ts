import 'fake-indexeddb/auto'
import { IDBFactory } from 'fake-indexeddb'
import { closeDb, STORES, transaction, request } from '../core/offline/db'

/** An empty browser: no database, and Web Locks, which jsdom lacks. */
export async function resetOfflineStore() {
  // The new browser first: an app left mounted by an earlier test must not reopen the old database.
  globalThis.indexedDB = new IDBFactory()
  await closeDb()
  Object.defineProperty(navigator, 'locks', { configurable: true, value: fakeLocks() })
}

/** Exclusive locks only, granted in the order asked for. */
function fakeLocks() {
  const queues = new Map<string, Promise<unknown>>()
  return {
    request<T>(name: string, run: () => Promise<T>): Promise<T> {
      const result = (queues.get(name) ?? Promise.resolve()).then(run)
      queues.set(
        name,
        result.catch(() => {}),
      )
      return result
    },
  }
}

/** Every row of every store, with binary values decoded as text, to search for plain text. */
export async function dumpDatabase(): Promise<string> {
  const rows = await transaction(STORES, 'readonly', async (tx) =>
    Promise.all(STORES.map((store) => request(tx.objectStore(store).getAll()))),
  )
  return JSON.stringify(rows, (_key, value: unknown) =>
    ArrayBuffer.isView(value) ? new TextDecoder().decode(value) : value,
  )
}

import 'fake-indexeddb/auto'
import { IDBFactory } from 'fake-indexeddb'
import { closeDb, STORES, transaction, request } from '../core/offline/db'
import type { CopyBinding, RecoveryKey, SealedCopy } from '../core/offline/sealedCopy'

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

const base64 = (bytes: ArrayBuffer) => btoa(String.fromCharCode(...new Uint8Array(bytes)))
const unbase64 = (text: string) => Uint8Array.from(atob(text), (c) => c.charCodeAt(0))

/**
 * The server's side of a sealed copy, as `sync/RecoveryKeys.java` and `SealedCopy.java` do it. The real server is
 * checked against the browser by the SC3 test.
 */
export async function testRecoveryKey(id = 'key-1') {
  const pair = await crypto.subtle.generateKey(
    {
      name: 'RSA-OAEP',
      modulusLength: 3072,
      publicExponent: new Uint8Array([1, 0, 1]),
      hash: 'SHA-256',
    },
    false,
    ['wrapKey', 'unwrapKey'],
  )
  const spki = await crypto.subtle.exportKey('spki', pair.publicKey)

  async function open(copy: SealedCopy, binding: CopyBinding) {
    const dataKey = await crypto.subtle.unwrapKey(
      'raw',
      unbase64(copy.wrappedKey),
      pair.privateKey,
      { name: 'RSA-OAEP' },
      { name: 'AES-GCM' },
      false,
      ['decrypt'],
    )
    const fields = [
      'ahms.offline-copy.v1',
      binding.deviceId,
      String(binding.seq),
      binding.idempotencyKey,
      binding.authorId,
    ].flatMap((field) => {
      const bytes = new TextEncoder().encode(field)
      const length = new Uint8Array(4)
      new DataView(length.buffer).setUint32(0, bytes.length)
      return [...length, ...bytes]
    })
    const plain = await crypto.subtle.decrypt(
      { name: 'AES-GCM', iv: unbase64(copy.iv), additionalData: new Uint8Array(fields) },
      dataKey,
      unbase64(copy.data),
    )
    return new TextDecoder().decode(plain)
  }

  return { info: { id, publicKey: base64(spki) } satisfies RecoveryKey, open }
}

import { beforeEach, describe, expect, it } from 'vitest'
import { resetOfflineStore } from '../../test/offline'
import { openDb, request, STORES, transaction } from './db'

describe('offline database', () => {
  beforeEach(resetOfflineStore)

  it('opens version 1 with the five stores', async () => {
    const db = await openDb()
    expect(db.version).toBe(1)
    expect([...db.objectStoreNames].sort()).toEqual([...STORES].sort())
  })

  const count = () =>
    transaction(['counters'], 'readonly', (tx) => request(tx.objectStore('counters').count()))

  it('keeps what a write stored once it resolves', async () => {
    await transaction(['counters'], 'readwrite', async (tx) => {
      await request(tx.objectStore('counters').put(1, 'a'))
    })
    expect(await count()).toBe(1)
  })

  it('rejects an aborted write and keeps nothing of it', async () => {
    const write = transaction(['counters'], 'readwrite', async (tx) => {
      await request(tx.objectStore('counters').put(1, 'a'))
      throw new Error('stop')
    })
    await expect(write).rejects.toThrow('stop')
    expect(await count()).toBe(0)
  })

  it('rejects when the browser aborts the transaction', async () => {
    const write = transaction(['counters'], 'readwrite', (tx) => {
      tx.objectStore('counters').add(1, 'a')
      tx.objectStore('counters').add(2, 'a') // the same key twice aborts
    })
    await expect(write).rejects.toThrow()
    expect(await count()).toBe(0)
  })
})

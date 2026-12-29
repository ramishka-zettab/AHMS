import { beforeEach, describe, expect, it, vi } from 'vitest'
import { resetOfflineStore } from '../../test/offline'
import { closeDb, request, transaction } from './db'
import { saveDevice } from './device'
import { getRecord, putRecord } from './localStore'
import { addEntry, countPending, listEntries, readEntry, settleEntry } from './outbox'
import { closeVault, openVault } from './vault'

const A = { id: 'u1', username: 'a.perera' }
const register = (n: number) => ({
  entity: 'patient',
  type: 'patient.register',
  payload: { tempNumber: `TMP-REC1-000${n}`, registration: { firstName: `P${n}` } },
})
const entries = async () => Promise.all((await listEntries()).map(readEntry))

describe('outbox', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
    await openVault(A, 'pw')
  })

  it('gives each entry a UUID, entity, payload, created_at and status', async () => {
    const added = await addEntry(register(1))
    expect(added.seq).toBe(1)
    const [stored] = await entries()
    expect(stored).toMatchObject({
      seq: 1,
      userId: 'u1',
      entity: 'patient',
      type: 'patient.register',
      status: 'PENDING',
      payload: JSON.stringify(register(1).payload),
    })
    expect(stored!.idempotencyKey).toMatch(/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/)
    expect(Date.parse(stored!.createdAt)).not.toBeNaN()
    expect(stored!.eventAt).toBe(stored!.createdAt)
  })

  it('numbers parallel adds without gaps or repeats', async () => {
    const added = await Promise.all([1, 2, 3, 4, 5, 6, 7, 8].map((n) => addEntry(register(n))))
    expect(added.map((e) => e.seq).sort((a, b) => a - b)).toEqual([1, 2, 3, 4, 5, 6, 7, 8])
    expect(new Set(added.map((e) => e.idempotencyKey)).size).toBe(8)
  })

  it('takes the next number when another tab has used one meanwhile', async () => {
    await addEntry(register(1))
    const encrypt = crypto.subtle.encrypt.bind(crypto.subtle)
    vi.spyOn(crypto.subtle, 'encrypt').mockImplementationOnce(async (...args) => {
      // Another tab saves between this one reading the last number and writing.
      await transaction(['device'], 'readwrite', async (tx) => {
        const store = tx.objectStore('device')
        const row = await request(store.get('this'))
        store.put({ ...row, lastSeq: row.lastSeq + 1 }, 'this')
      })
      return encrypt(...args)
    })
    expect((await addEntry(register(2))).seq).toBe(3)
  })

  it('uses no number when an add fails', async () => {
    vi.spyOn(IDBObjectStore.prototype, 'add').mockImplementationOnce(() => {
      throw new Error('disk full')
    })
    await expect(addEntry(register(1))).rejects.toThrow('disk full')
    expect((await addEntry(register(2))).seq).toBe(1)
  })

  it('keeps order and content after closing and reopening', async () => {
    await addEntry(register(1))
    await addEntry(register(2))
    const before = await entries()
    await closeDb()
    closeVault()
    await openVault(A, 'pw')
    expect(await entries()).toEqual(before)
  })

  it('drops the payload once uploaded and keeps it when refused', async () => {
    await addEntry(register(1))
    await addEntry(register(2))
    await settleEntry(1, { status: 'UPLOADED', resultId: 'PID000001' })
    await settleEntry(2, { status: 'REJECTED', code: 'VALIDATION_FAILED' })
    const [uploaded, rejected] = await entries()
    expect(uploaded).toMatchObject({ status: 'UPLOADED', resultId: 'PID000001' })
    expect(uploaded!.payload).toBeUndefined()
    expect(rejected).toMatchObject({ status: 'REJECTED', code: 'VALIDATION_FAILED' })
    expect(rejected!.payload).toBe(JSON.stringify(register(2).payload))
    expect(await countPending()).toBe(0)
  })

  it('swaps the temporary number in the records in the same transaction', async () => {
    await putRecord('patient', 'p1', { pid: 'TMP-REC1-0001' })
    await addEntry(register(1))
    await addEntry(register(2))
    await settleEntry(1, {
      status: 'UPLOADED',
      resultId: 'PID000001',
      swap: { from: 'TMP-REC1-0001', to: 'PID000001' },
    })
    expect(await getRecord('patient', 'p1')).toEqual({ pid: 'PID000001' })
    expect((await entries())[1]!.payload).toContain('TMP-REC1-0002') // waiting entries are not touched
  })

  it('counts waiting entries per user', async () => {
    await addEntry(register(1))
    expect(await countPending('u1')).toBe(1)
    expect(await countPending('u2')).toBe(0)
  })
})

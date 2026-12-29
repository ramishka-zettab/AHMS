import { beforeEach, describe, expect, it } from 'vitest'
import { resetOfflineStore } from '../../test/offline'
import { KDF_ITERATIONS, WrongPasswordError } from './crypto'
import { request, transaction } from './db'
import { saveDevice } from './device'
import { getRecord, putRecord } from './localStore'
import { addEntry, listEntries, readEntry } from './outbox'
import {
  closeVault,
  needsPreviousPassword,
  openUserId,
  openVault,
  PendingEntriesError,
  replaceVault,
  requireVault,
  rewrapVault,
  StoreLockedError,
  vaultUsername,
} from './vault'

const A = { id: 'u1', username: 'a.perera' }
const B = { id: 'u2', username: 'b.silva' }
const entry = { entity: 'patient', type: 'patient.register', payload: { name: 'Nimali' } }

describe('vault', () => {
  beforeEach(async () => {
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
  })

  it('is created on first use and then opens with the password only', async () => {
    expect(await openVault(A, 'pw')).toBe('open')
    await putRecord('patient', '1', { name: 'Nimali' })
    closeVault()

    expect(await openVault(A, 'wrong')).toBe('previous-password-needed')
    expect(openUserId.value).toBeNull()
    expect(needsPreviousPassword.value).toBe(true)

    expect(await openVault(A, 'pw')).toBe('open')
    expect(await getRecord('patient', '1')).toEqual({ name: 'Nimali' })
    expect(await vaultUsername('u1')).toBe('a.perera')
  })

  it('stores the number of rounds with the vault', async () => {
    await openVault(A, 'pw')
    const row = await transaction(['vaults'], 'readonly', (tx) =>
      request(tx.objectStore('vaults').get('u1')),
    )
    expect(row.iterations).toBe(KDF_ITERATIONS)
  })

  it('refuses every read and write once closed', async () => {
    await openVault(A, 'pw')
    closeVault()
    expect(() => requireVault()).toThrow(StoreLockedError)
    await expect(putRecord('patient', '1', {})).rejects.toBeInstanceOf(StoreLockedError)
    await expect(getRecord('patient', '1')).rejects.toBeInstanceOf(StoreLockedError)
    await expect(addEntry(entry)).rejects.toBeInstanceOf(StoreLockedError)
  })

  it('stays closed when it is closed while still opening', async () => {
    const opening = openVault(A, 'pw')
    closeVault()
    expect(await opening).toBe('cancelled')
    expect(openUserId.value).toBeNull()
  })

  it('keeps old entries readable after a re-wrap with the previous password', async () => {
    await openVault(A, 'old')
    await addEntry(entry)
    closeVault()
    await openVault(A, 'new')

    await expect(rewrapVault('not-it')).rejects.toBeInstanceOf(WrongPasswordError)
    await rewrapVault('old')
    expect(needsPreviousPassword.value).toBe(false)

    closeVault()
    expect(await openVault(A, 'new')).toBe('open')
    const [row] = await listEntries()
    expect((await readEntry(row!)).payload).toBe(JSON.stringify(entry.payload))
  })

  it('will not make a new vault while that user has waiting entries', async () => {
    await openVault(A, 'old')
    await addEntry(entry)
    closeVault()
    await openVault(A, 'new')

    await expect(replaceVault()).rejects.toBeInstanceOf(PendingEntriesError)
    closeVault()
    expect(await openVault(A, 'old')).toBe('open')
  })

  it('makes a new vault, without the old records, when nothing is waiting', async () => {
    await openVault(B, 'b')
    await putRecord('patient', '1', { keep: true })
    await openVault(A, 'old')
    await putRecord('patient', '1', { name: 'Nimali' })
    closeVault()
    await openVault(A, 'new')

    await replaceVault()

    expect(openUserId.value).toBe('u1')
    expect(await getRecord('patient', '1')).toBeUndefined()
    await openVault(B, 'b')
    expect(await getRecord('patient', '1')).toEqual({ keep: true })
  })

  it('does not let user B read the records of user A', async () => {
    await openVault(A, 'pw')
    await putRecord('patient', '1', { name: 'Nimali' })
    await openVault(B, 'pw')
    expect(await getRecord('patient', '1')).toBeUndefined()

    // Even a row copied to B's name on disk cannot be read with B's key.
    await transaction(['records'], 'readwrite', async (tx) => {
      const records = tx.objectStore('records')
      const row = await request(records.get(['u1', 'patient', '1']))
      records.put({ ...row, userId: 'u2' })
    })
    await expect(getRecord('patient', '1')).rejects.toThrow()
  })
})

import { beforeEach, describe, expect, it } from 'vitest'
import { resetOfflineStore } from '../../test/offline'
import {
  decryptJson,
  deriveWrappingKey,
  KDF_ITERATIONS,
  unwrapDataKey,
  WrongPasswordError,
} from './crypto'
import { request, transaction } from './db'
import { saveDevice } from './device'
import { getRecord, putRecord } from './localStore'
import { addEntry, listEntries, readEntry, settleEntry } from './outbox'
import {
  changeVaultPassword,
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

  it('moves to a new password while open, without asking for the previous one', async () => {
    await openVault(A, 'pw')
    await putRecord('patient', '1', { name: 'Nimali' })

    await changeVaultPassword('u1', 'pw', 'new-pw')
    expect(needsPreviousPassword.value).toBe(false)
    expect(openUserId.value).toBe('u1')

    closeVault()
    expect(await openVault(A, 'new-pw')).toBe('open')
    expect(await getRecord('patient', '1')).toEqual({ name: 'Nimali' })
  })

  it('is left as it was when the previous password does not open it', async () => {
    await openVault(A, 'pw')
    closeVault()
    await expect(changeVaultPassword('u1', 'wrong', 'new-pw')).rejects.toThrow(WrongPasswordError)
    expect(await openVault(A, 'pw')).toBe('open')
  })

  it('does not overwrite a data key that another tab put there meanwhile', async () => {
    await openVault(A, 'pw')
    const change = changeVaultPassword('u1', 'pw', 'new-pw')
    // Queued after the change has read the row and before it writes, as another tab would be.
    const replaced = transaction(['vaults'], 'readwrite', async (tx) => {
      const vaults = tx.objectStore('vaults')
      const row = (await request(vaults.get('u1'))) as { keyId: string }
      vaults.put({ ...row, keyId: 'made-elsewhere' })
    })
    await Promise.all([change, replaced])

    closeVault()
    expect(await openVault(A, 'pw')).toBe('open')
  })

  it('has nothing to move for a user without a store', async () => {
    await changeVaultPassword('u2', 'pw', 'new-pw')
    expect(await vaultUsername('u2')).toBeNull()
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

  const vaultRow = () =>
    transaction(['vaults'], 'readonly', (tx) => request(tx.objectStore('vaults').get('u1')))

  it('keeps the old wrapped keys, so refused entries can still be recovered', async () => {
    await openVault(A, 'first')
    await addEntry(entry)
    await settleEntry(1, { status: 'REJECTED', code: 'VALIDATION_FAILED' })
    for (const password of ['second', 'third']) {
      await openVault(A, password)
      await replaceVault()
    }

    const { retired } = await vaultRow()
    expect(retired).toHaveLength(2)
    const [old] = retired
    const kek = await deriveWrappingKey('first', old.salt, old.iterations)
    const key = await unwrapDataKey(old.key, kek, ['vaults', 'u1'])
    const [row] = await listEntries()
    const place = ['outbox', row!.seq, row!.idempotencyKey, row!.userId]
    expect(await decryptJson(key, row!.body, place)).toMatchObject({
      payload: JSON.stringify(entry.payload),
    })
  })

  it('keeps the key id and the retired keys through a re-wrap', async () => {
    await openVault(A, 'first')
    await openVault(A, 'second')
    await replaceVault()
    const before = await vaultRow()
    await openVault(A, 'third')
    await rewrapVault('second')
    const after = await vaultRow()
    expect(before.keyId).toEqual(expect.any(String))
    expect(before.retired).toHaveLength(1)
    expect(after.keyId).toBe(before.keyId)
    expect(after.retired).toEqual(before.retired)
  })

  /** What another tab does after "forgotten": the store on disk gets a new data key. */
  async function replacedElsewhere() {
    await transaction(['vaults'], 'readwrite', async (tx) => {
      const vaults = tx.objectStore('vaults')
      vaults.put({ ...(await request(vaults.get('u1'))), keyId: 'another-key' })
    })
  }

  it.each([
    ['an entry', () => addEntry(entry)],
    ['a record', () => putRecord('patient', '1', { name: 'Nimali' })],
  ])('refuses to save %s with a key that was replaced meanwhile, and locks', async (_n, save) => {
    await openVault(A, 'pw')
    await replacedElsewhere()

    await expect(save()).rejects.toBeInstanceOf(StoreLockedError)

    expect(openUserId.value).toBeNull()
    expect(await listEntries()).toHaveLength(0)
    const records = await transaction(['records'], 'readonly', (tx) =>
      request(tx.objectStore('records').count()),
    )
    expect(records).toBe(0)
    await openVault(A, 'pw')
    expect((await addEntry(entry)).seq).toBe(1) // no number was used up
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

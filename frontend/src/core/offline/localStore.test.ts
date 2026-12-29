import { beforeEach, describe, expect, it } from 'vitest'
import { dumpDatabase, resetOfflineStore } from '../../test/offline'
import { saveDevice } from './device'
import { getRecord, listRecords, putRecord, removeRecord, swapValue } from './localStore'
import { addEntry } from './outbox'
import { closeVault, openVault } from './vault'

const NAME = 'Zzunique Nimali'
const PHONE = '0771234567'

describe('encrypted records', () => {
  beforeEach(async () => {
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
    await openVault({ id: 'u1', username: 'a.perera' }, 'pw')
  })

  it('puts, gets, lists and removes', async () => {
    await putRecord('patient', '1', { name: NAME })
    await putRecord('patient', '2', { name: 'Other' })
    await putRecord('visit', '1', { note: 'x' })
    expect(await getRecord('patient', '1')).toEqual({ name: NAME })
    expect((await listRecords('patient')).map((r) => r.id)).toEqual(['1', '2'])
    await removeRecord('patient', '1')
    expect(await getRecord('patient', '1')).toBeUndefined()
    expect(await listRecords('patient')).toHaveLength(1)
  })

  it('leaves no name, phone or payload text anywhere in the database', async () => {
    await putRecord('patient', '1', { name: NAME, mobile: PHONE })
    await addEntry({
      entity: 'patient',
      type: 'patient.register',
      payload: { tempNumber: 'TMP-REC1-0001', registration: { firstName: NAME, mobile: PHONE } },
    })
    const dump = await dumpDatabase()
    for (const secret of [NAME, PHONE, 'TMP-REC1-0001', 'patient.register', 'firstName']) {
      expect(dump).not.toContain(secret)
    }
  })

  it('swaps a whole value only, never part of a longer text or a field name', async () => {
    await putRecord('patient', '1', {
      pid: 'TMP-REC1-0001',
      list: ['TMP-REC1-0001'],
      note: 'was TMP-REC1-0001',
      'TMP-REC1-0001': 'key',
    })
    await swapValue('TMP-REC1-0001', 'PID000001')
    expect(await getRecord('patient', '1')).toEqual({
      pid: 'PID000001',
      list: ['PID000001'],
      note: 'was TMP-REC1-0001',
      'TMP-REC1-0001': 'key',
    })
  })
})

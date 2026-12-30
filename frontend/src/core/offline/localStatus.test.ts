import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { resetOfflineStore } from '../../test/offline'
import { transaction } from './db'
import { DEVICE_KEY, readDeviceRow, saveDevice, saveUploadPolicy } from './device'
import { localStatus, refreshLocalStatus } from './localStatus'
import { addEntry, settleEntry } from './outbox'
import { closeVault, openVault } from './vault'

const SAVED = new Date('2026-03-01T08:00:00Z')
const HOUR = 3_600_000
const setUp = () => saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
const register = () => addEntry({ entity: 'patient', type: 'patient.register', payload: {} })
const at = async (hoursLater: number) => {
  vi.setSystemTime(SAVED.getTime() + hoursLater * HOUR)
  await refreshLocalStatus()
}

describe('local status', () => {
  beforeEach(async () => {
    closeVault()
    await resetOfflineStore()
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(SAVED)
  })
  afterEach(() => vi.useRealTimers())

  it('is empty on a computer that is not set up', async () => {
    await refreshLocalStatus()
    expect(localStatus).toMatchObject({ registered: false, pending: 0, overdue: false })
  })

  it('counts waiting changes of every user and lists refused ones too', async () => {
    await setUp()
    await openVault({ id: 'u1', username: 'a.perera' }, 'pw')
    await register()
    await register()
    await register()
    await settleEntry(1, { status: 'UPLOADED' })
    await settleEntry(2, { status: 'REJECTED', code: 'VALIDATION_FAILED' })
    await refreshLocalStatus()

    expect(localStatus.pending).toBe(1)
    expect(localStatus.entries.map((e) => [e.seq, e.status, e.savedAt])).toEqual([
      [2, 'REJECTED', SAVED.toISOString()],
      [3, 'PENDING', SAVED.toISOString()],
    ])
    expect(localStatus.entries[0]).not.toHaveProperty('body')
  })

  it('is overdue once the oldest waiting change is as old as the setting says', async () => {
    await setUp()
    await openVault({ id: 'u1', username: 'a.perera' }, 'pw')
    await saveUploadPolicy({ warnAfterHours: 4 })
    await register()

    await at(3.99)
    expect(localStatus.overdue).toBe(false)
    await at(4)
    expect(localStatus).toMatchObject({ overdue: true, warnAfterHours: 4 })

    await settleEntry(1, { status: 'UPLOADED' })
    await refreshLocalStatus()
    expect(localStatus.overdue).toBe(false)
  })

  it('does not assume a time limit that was never fetched', async () => {
    await setUp()
    await openVault({ id: 'u1', username: 'a.perera' }, 'pw')
    await register()
    await at(1000)
    expect(localStatus.overdue).toBe(false)
  })

  it('keeps the last upload time across a reload', async () => {
    await setUp()
    await transaction(['device'], 'readwrite', async (tx) => {
      const row = await readDeviceRow(tx)
      tx.objectStore('device').put({ ...row, lastUploadAt: SAVED.toISOString() }, DEVICE_KEY)
    })
    await refreshLocalStatus()
    expect(localStatus.lastUploadAt).toBe(SAVED.toISOString())
  })
})

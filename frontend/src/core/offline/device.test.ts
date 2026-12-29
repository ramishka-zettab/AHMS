import { beforeEach, describe, expect, it } from 'vitest'
import { dumpDatabase, resetOfflineStore } from '../../test/offline'
import { closeDb } from './db'
import { device, isRegistered, loadDevice, readCredential, saveDevice } from './device'

const REC1 = { shortName: 'REC1', department: 'Reception', wardMain: false }

describe('this computer', () => {
  beforeEach(async () => {
    await resetOfflineStore()
    await loadDevice()
  })

  it('is not set up until a registration is saved', async () => {
    expect(await isRegistered()).toBe(false)
    await saveDevice(REC1, 'secret-credential')
    expect(await isRegistered()).toBe(true)
    await closeDb()
    expect(await loadDevice()).toEqual(REC1)
    expect(device.value).toEqual(REC1)
  })

  it('keeps the credential only encrypted', async () => {
    await saveDevice(REC1, 'secret-credential')
    expect(await dumpDatabase()).not.toContain('secret-credential')
    expect(await readCredential()).toBe('secret-credential')
  })

  it('refuses to be set up a second time, so upload numbers never restart', async () => {
    await saveDevice(REC1, 'one')
    await expect(saveDevice({ ...REC1, shortName: 'REC2' }, 'two')).rejects.toThrow()
    expect((await loadDevice())?.shortName).toBe('REC1')
  })

  it('counts as not set up where the browser has no database', async () => {
    await closeDb()
    Reflect.deleteProperty(globalThis, 'indexedDB')
    expect(await isRegistered()).toBe(false)
  })
})

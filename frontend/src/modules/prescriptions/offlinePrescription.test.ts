import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { saveDevice } from '../../core/offline/device'
import { applyPulled } from '../../core/offline/localStore'
import { addEntry } from '../../core/offline/outbox'
import { closeVault, openVault } from '../../core/offline/vault'
import { resetOfflineStore } from '../../test/offline'
import {
  nextPrescriptionTempNumber,
  normalisePaperNo,
  storedEntryData,
  storedPatientName,
  waitingPaperNumbers,
} from './offlinePrescription'

// 00:30 on 30 December in the hospital, still the 29th in UTC.
const NOW = new Date('2026-12-29T19:00:00Z')

const entryData = (date: string) => ({
  date,
  visits: [{ visitId: 1, visitNo: 'V1', tokenNo: '1', pid: 'PID1', patientName: 'A', doctorId: 5 }],
  doctors: [{ doctorId: 5, name: 'Doctor 5', title: null }],
  medicines: [],
  paperNos: ['P-000001'],
})

const snapshot = (value: unknown) =>
  applyPulled({
    reset: false,
    dropBefore: null,
    records: [
      { entity: 'snapshot', id: 'prescriptionEntry', value },
      {
        entity: 'patient',
        id: '3',
        value: { id: 3, pid: 'PID-T3', firstName: 'Sample', lastName: 'Three' },
      },
    ],
  })

describe('paper numbers', () => {
  it.each([
    ['123', 'P-000123'],
    ['p-000123', 'P-000123'],
    ['P 12 345', 'P-012345'],
    ['P123456', 'P-123456'],
  ])('writes %s as %s', (typed, stored) => {
    expect(normalisePaperNo(typed)).toBe(stored)
  })

  it.each(['', '12', '1234567', 'A-123', 'P--123', '12.5'])('refuses %j', (typed) => {
    expect(normalisePaperNo(typed)).toBeNull()
  })
})

describe('what this computer holds for prescription entry', () => {
  beforeEach(async () => {
    closeVault()
    await resetOfflineStore()
    vi.useFakeTimers({ toFake: ['Date'], now: NOW })
    await saveDevice({ shortName: 'REC1', department: 'Pharmacy', wardMain: false }, 'c')
    await openVault({ id: 'u1', username: 'test.user' }, 'pw')
  })
  afterEach(() => void vi.useRealTimers())

  it("gives today's visits and paper numbers", async () => {
    await snapshot(entryData('2026-12-30'))
    expect(await storedEntryData()).toEqual(entryData('2026-12-30'))
  })

  it('drops the visits and paper numbers of an earlier day, and keeps the rest', async () => {
    await snapshot(entryData('2026-12-29'))
    expect(await storedEntryData()).toEqual({
      ...entryData('2026-12-29'),
      visits: [],
      paperNos: [],
    })
  })

  it('gives nothing when none was pulled, or the user may not enter', async () => {
    expect(await storedEntryData()).toBeNull()
    await snapshot(null)
    expect(await storedEntryData()).toBeNull()
  })

  it('names a patient kept here by the exact number', async () => {
    await snapshot(null)
    expect(await storedPatientName('PID-T3')).toBe('Sample Three')
    expect(await storedPatientName('PID-T')).toBeNull()
  })

  it('lists the paper numbers still waiting to upload', async () => {
    await addEntry({
      entity: 'prescription',
      type: 'pharmacy.prescription',
      payload: { paperNo: 'P-000009' },
    })
    await addEntry({
      entity: 'prescription',
      type: 'pharmacy.prescription',
      payload: { paperNo: null },
    })
    expect(await waitingPaperNumbers()).toEqual(['P-000009'])
  })

  it("makes this computer's own temporary numbers", async () => {
    expect(await nextPrescriptionTempNumber('REC1')).toBe('RX-REC1-0001')
    expect(await nextPrescriptionTempNumber('REC1')).toBe('RX-REC1-0002')
  })
})

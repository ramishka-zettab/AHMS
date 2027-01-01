/**
 * What the prescription screen does without a connection (AHMS-116): it reads the visits, doctors and medicines kept on
 * this computer and numbers the prescription itself. The server checks everything again on upload.
 */
import { createIdbCounterStore } from '../../core/offline/counterStore'
import { getRecord, listRecords } from '../../core/offline/localStore'
import { waitingEntries } from '../../core/offline/outbox'
import { createTempNumberGenerator } from '../../core/offline/tempNumber'
import { hospitalDate } from '../opd/offlineWalkIn'
import type { EntryData } from './api'

export const CHANGE_TYPE = 'pharmacy.prescription'
const DIGITS = 6

/** The number printed on a pad as the server stores it, `P-000123`; null when it is not one. */
export function normalisePaperNo(typed: string): string | null {
  const match = /^(?:P-?)?(\d{3,6})$/.exec(typed.replace(/\s+/g, '').toUpperCase())
  return match ? `P-${match[1]!.padStart(DIGITS, '0')}` : null
}

/** What was last pulled here. Visits and paper numbers count only on the day they are of. */
export async function storedEntryData(): Promise<EntryData | null> {
  const stored = await getRecord<EntryData | null>('snapshot', 'prescriptionEntry')
  if (!stored) return null
  return stored.date === hospitalDate() ? stored : { ...stored, visits: [], paperNos: [] }
}

/** The name of the patient with exactly this number, if this computer holds them. */
export async function storedPatientName(pid: string): Promise<string | null> {
  const patients = await listRecords<{ pid: string; firstName: string; lastName: string | null }>(
    'patient',
  )
  const found = patients.find((p) => p.value.pid === pid)?.value
  return found ? [found.firstName, found.lastName].filter(Boolean).join(' ') : null
}

/** The paper numbers of this user's prescriptions that have not reached the server. */
export async function waitingPaperNumbers(): Promise<string[]> {
  return (await waitingEntries<{ paperNo: string | null }>(CHANGE_TYPE))
    .map((entry) => entry.payload.paperNo)
    .filter((paperNo): paperNo is string => !!paperNo)
}

/** This computer's next temporary number, `RX-<device>-0001`. */
export function nextPrescriptionTempNumber(deviceShortName: string): Promise<string> {
  const numbers = createTempNumberGenerator(deviceShortName, createIdbCounterStore())
  return numbers.next(CHANGE_TYPE, { prefix: 'RX', width: 4 })
}

/**
 * What the walk-in screen does without a connection (AHMS-100): it reads the patients and doctors kept on this
 * computer and gives the token itself. The server checks everything again when the walk-in is uploaded.
 */
import { HOSPITAL_TIME_ZONE } from '../../core/i18n/formats'
import { createIdbCounterStore } from '../../core/offline/counterStore'
import { getRecord, listRecords } from '../../core/offline/localStore'
import { listEntries, readEntry } from '../../core/offline/outbox'
import { openUserId } from '../../core/offline/vault'
import type { DoctorOnDuty } from './api'

export interface LocalPatient {
  /** Absent for a patient registered on this computer and not yet uploaded. */
  id?: number
  pid: string
  name: string
  patientType: string | null
}

interface StoredPatient {
  id: number
  pid: string
  firstName: string
  lastName: string | null
  mobile: string | null
  nic?: string | null
  patientType: string
  status: string
}

interface StoredDoctors {
  date: string
  doctors: {
    doctorId: number
    name: string
    title: string | null
    room: string | null
    waiting: number
    sessions: { weekday: number; from: string; to: string }[]
    leave: { from: string; to: string }[]
  }[]
}

/** A doctor as far as this computer knows. The waiting count is null when it is from an earlier day. */
export type OfflineDoctor = Omit<DoctorOnDuty, 'waiting'> & { waiting: number | null }

const fullName = (p: { firstName?: string; lastName?: string | null }) =>
  [p.firstName, p.lastName].filter(Boolean).join(' ')

/** The day in the hospital as yyyy-MM-dd, whatever the computer's clock zone; the server counts days the same way. */
export const hospitalDate = (at: Date = new Date()) =>
  at.toLocaleDateString('en-CA', { timeZone: HOSPITAL_TIME_ZONE })

export async function storedDoctors(): Promise<OfflineDoctor[]> {
  const stored = await getRecord<StoredDoctors | null>('snapshot', 'opdDoctors')
  const today = hospitalDate()
  const weekday = new Date(`${today}T00:00:00Z`).getUTCDay() || 7
  return (stored?.doctors ?? []).map((d) => {
    const sessions = d.sessions.filter((s) => s.weekday === weekday)
    const from = sessions.map((s) => s.from).sort()[0] ?? null
    const to =
      sessions
        .map((s) => s.to)
        .sort()
        .at(-1) ?? null
    const away = d.leave.some((l) => l.from <= today && today <= l.to)
    return {
      doctorId: d.doctorId,
      name: d.name,
      title: d.title,
      room: d.room,
      from,
      to,
      onDuty: sessions.length > 0 && !away,
      waiting: stored!.date === today ? d.waiting : null,
      estimatedWaitMinutes: null,
    }
  })
}

/** The signed-in user's own waiting entries of one type. */
export async function waiting<T>(type: string): Promise<{ payload: T; eventAt: string }[]> {
  const rows = (await listEntries()).filter(
    // One handed over for approval was saved under a password its author has forgotten, and cannot be read.
    (r) => r.status === 'PENDING' && r.userId === openUserId.value && !r.handOver,
  )
  const entries = await Promise.all(rows.map(readEntry))
  return entries
    .filter((e) => e.type === type)
    .map((e) => ({ payload: JSON.parse(e.payload!) as T, eventAt: e.eventAt }))
}

/** Active patients kept here, and those registered here and not yet uploaded, matching the text. */
export async function searchLocalPatients(query: string): Promise<LocalPatient[]> {
  const q = query.toLowerCase()
  const matches = (...values: (string | null | undefined)[]) =>
    values.some((v) => v?.toLowerCase().includes(q))
  const registered = await waiting<{
    tempNumber: string
    registration: {
      firstName?: string
      lastName?: string | null
      mobile?: string | null
      nic?: string | null
      patientType?: string | null
    }
  }>('patient.register')
  const stored = await listRecords<StoredPatient>('patient')
  return [
    ...registered
      .map(({ payload }) => payload)
      .filter((p) =>
        matches(p.tempNumber, fullName(p.registration), p.registration.mobile, p.registration.nic),
      )
      .map((p) => ({
        pid: p.tempNumber,
        name: fullName(p.registration),
        patientType: p.registration.patientType ?? null,
      })),
    ...stored
      .map(({ value }) => value)
      .filter((p) => p.status === 'ACTIVE' && matches(p.pid, fullName(p), p.mobile, p.nic))
      .map((p) => ({ id: p.id, pid: p.pid, name: fullName(p), patientType: p.patientType })),
  ]
}

/** Whether this patient already has a walk-in from today waiting to upload. */
export async function hasWaitingWalkIn(pid: string): Promise<boolean> {
  return (await waiting<{ pid: string }>('opd.walk-in')).some(
    (e) => e.payload.pid === pid && hospitalDate(new Date(e.eventAt)) === hospitalDate(),
  )
}

/** This computer's next token of the day, for example W-REC1-001, in its own series so two never clash. */
export async function nextOfflineToken(deviceShortName: string): Promise<string> {
  const count = await createIdbCounterStore().next(`opd.walk-in:${hospitalDate()}`)
  return `W-${deviceShortName}-${String(count).padStart(3, '0')}`
}

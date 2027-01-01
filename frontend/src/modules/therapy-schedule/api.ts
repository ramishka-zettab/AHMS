import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { Allergy, AllergyStatus } from '../patients/api'
import { createTreatmentPlansApi, type PatientPlans } from '../treatment-plans/api'

const BASE = '/api/v1/treatment'

export type SessionStatus =
  'SCHEDULED' | 'IN_PROGRESS' | 'DONE' | 'PARTIAL' | 'SKIPPED' | 'CANCELLED' | 'NO_SHOW'

interface TherapyNames {
  therapyNameEn: string
  therapyNameSi: string | null
  therapyNameTa: string | null
}

export interface RoomInput {
  name: string
  roomType: string
  active: boolean
}
export interface Room extends RoomInput {
  id: number
  version: number
}

export interface TherapistInput {
  genderCode: string
  active: boolean
}
export interface TherapistProfile extends TherapistInput {
  id: number
  userId: number
  name: string
  version: number
}

/** Times are HH:mm:ss in the hospital's time. */
export interface Session extends TherapyNames {
  id: number
  pid: string
  patientName: string
  therapyId: number
  roomId: number
  therapistIds: number[]
  time: string
  endsAt: string
  /** When the room and the therapists are free again, after the buffer. */
  freeFrom: string
  status: SessionStatus
  reasonCode: string | null
}

export interface ScheduleDay {
  date: string
  /** Empty while the hospital has not set them: then nothing can be booked. */
  slotTimes: string[]
  bufferMinutes: number | null
  sameSexRule: boolean
  rooms: Room[]
  therapists: { id: number; name: string; genderCode: string; active: boolean }[]
  sessions: Session[]
}

export interface Booking {
  pid: string
  therapyId: number
  planLineId: number | null
  roomId: number
  therapistIds: number[]
  date: string
  time: string
}

export interface MySession extends TherapyNames {
  id: number
  pid: string
  patientName: string
  sexCode: string
  age: number
  allergyStatus: AllergyStatus
  allergies: Allergy[]
  roomName: string
  time: string
  endsAt: string
  status: SessionStatus
  reasonCode: string | null
  /** Of the package the patient's plan uses; null without a package. */
  sessionsLeft: number | null
  /** The blood pressure window applies before it starts (AHMS-69). */
  usesHeat: boolean
  /** The rule an offline start did not meet by the time it was uploaded. */
  ruleMissed: 'PRE_CHECK_MISSING' | 'BP_WINDOW_NOT_SET' | 'BP_OUTSIDE_WINDOW' | null
}

export interface SessionStart {
  systolic: number
  diastolic: number
  /** Codes of the list `session_pre_check`. */
  preChecks: string[]
}

export type Outcome = 'DONE' | 'PARTIAL' | 'SKIPPED'
export interface SessionEnd {
  outcome: Outcome
  reasonCode: string | null
  /** The state seen: a session that runs is skipped only by someone who saw it running. */
  from: 'SCHEDULED' | 'IN_PROGRESS'
}

/** Patient numbers travel in the body, never in the URL. */
export function createTherapyScheduleApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async day(date: string): Promise<ScheduleDay> {
      return (await client.get<ScheduleDay>(`${BASE}/sessions`, { params: { date } })).data
    },
    /** The patient, their plans and the therapies in use. */
    patient(pid: string): Promise<PatientPlans> {
      return createTreatmentPlansApi(client).lookup(pid)
    },
    async book(booking: Booking): Promise<void> {
      await client.post(`${BASE}/sessions`, booking)
    },
    async leave(id: number, how: 'cancel' | 'no-show', reasonCode: string): Promise<void> {
      await client.post(`${BASE}/sessions/${id}/${how}`, { reasonCode })
    },
    async mine(date: string): Promise<MySession[]> {
      return (await client.get<MySession[]>(`${BASE}/sessions/mine`, { params: { date } })).data
    },
    /** The same start or end again changes nothing. */
    async start(id: number, start: SessionStart): Promise<void> {
      await client.post(`${BASE}/sessions/${id}/start`, start)
    },
    async end(id: number, end: SessionEnd): Promise<void> {
      await client.post(`${BASE}/sessions/${id}/end`, end)
    },
    async rooms(): Promise<Room[]> {
      return (await client.get<Room[]>(`${BASE}/rooms`)).data
    },
    async addRoom(room: RoomInput): Promise<void> {
      await client.post(`${BASE}/rooms`, room)
    },
    async changeRoom(id: number, room: RoomInput, version: number): Promise<void> {
      await client.put(`${BASE}/rooms/${id}`, { ...room, version })
    },
    async therapists(): Promise<TherapistProfile[]> {
      return (await client.get<TherapistProfile[]>(`${BASE}/therapists`)).data
    },
    /** Accounts that can still be given a profile. */
    async accounts(): Promise<{ id: number; name: string }[]> {
      return (await client.get<{ id: number; name: string }[]>(`${BASE}/therapists/users`)).data
    },
    async addTherapist(userId: number | null, therapist: TherapistInput): Promise<void> {
      await client.post(`${BASE}/therapists`, { userId, ...therapist })
    },
    async changeTherapist(id: number, therapist: TherapistInput, version: number): Promise<void> {
      await client.put(`${BASE}/therapists/${id}`, { ...therapist, version })
    },
  }
}

export type TherapyScheduleApi = ReturnType<typeof createTherapyScheduleApi>

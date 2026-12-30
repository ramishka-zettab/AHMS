import type { Allergy, AllergyStatus } from '../patients/api'

export type VisitType = 'PAYING' | 'NON_PAYING'

export interface QueueEntry {
  tokenId: number
  tokenNo: string
  patientId: number
  pid: string
  patientName: string
  visitType: VisitType
  late: boolean
}

export interface QueueRoom {
  doctorId: number
  room: string | null
  title: string | null
  current: QueueEntry | null
  waiting: QueueEntry[]
}

export interface BookedEntry {
  appointmentId: number
  doctorId: number
  room: string | null
  pid: string
  patientName: string
  startsAt: string
}

export interface QueueBoard {
  rooms: QueueRoom[]
  booked: BookedEntry[]
}

export interface DisplayRoom {
  doctorId: number
  room: string | null
  title: string | null
  current: string | null
  next: string[]
}

export interface QueueTicket {
  tokenId: number
  tokenNo: string
  room: string | null
  date: string
  issuedAt: string
}

/** One patient of a doctor's day. A booking that has not been checked in has no token. */
export interface MyQueueEntry {
  tokenId: number | null
  appointmentId: number | null
  tokenNo: string | null
  patientId: number
  pid: string
  patientName: string
  sexCode: string
  age: number
  /** When they arrived, are booked for or were seen, by the list the row is in. */
  time: string
  visitType: VisitType
  allergyStatus: AllergyStatus
  allergies: Allergy[]
}

export interface MyQueue {
  /** Null when the signed-in account has no doctor profile. */
  doctorId: number | null
  room: string | null
  current: MyQueueEntry | null
  waiting: MyQueueEntry[]
  toArrive: MyQueueEntry[]
  seen: MyQueueEntry[]
}

/** The home page's figures. No patient data. */
export interface MyQueueCounts {
  doctorId: number | null
  total: number
  waiting: number
  seen: number
}

/** How often the board and the waiting-room screen ask the server again. */
export const REFRESH_MS = 10_000

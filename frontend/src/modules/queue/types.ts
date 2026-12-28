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

/** How often the board and the waiting-room screen ask the server again. */
export const REFRESH_MS = 10_000

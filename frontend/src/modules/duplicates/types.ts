export const DUPLICATE_STATUSES = ['OPEN', 'NOT_DUPLICATE', 'CONFIRMED'] as const
export type DuplicateStatus = (typeof DUPLICATE_STATUSES)[number]

/** Rows per page of the review queue. */
export const QUEUE_PAGE_SIZE = 20
/** Same limits as the server for the reason of a "not the same person" decision. */
export const REASON_MIN_LENGTH = 4
export const REASON_MAX_LENGTH = 500

/** One side of a flagged pair. `sexCode` and `cityCode` are reference-data codes. */
export interface DuplicatePatient {
  id: number
  pid: string
  firstName: string
  lastName: string
  /** ISO date (yyyy-mm-dd), or null. */
  dateOfBirth: string | null
  sexCode: string | null
  mobile: string | null
  nic: string | null
  cityCode: string | null
  status: string
}

export interface DuplicateFlag {
  id: number
  status: DuplicateStatus
  score: number
  /** Rule keys that matched, e.g. SAME_NAME. */
  reasons: string[]
  createdAt: string
  decisionReason: string | null
  primaryPatientId: number | null
  decidedBy: string | null
  decidedAt: string | null
  patient: DuplicatePatient
  candidate: DuplicatePatient
}

export interface DuplicatePage {
  items: DuplicateFlag[]
  page: number
  size: number
  totalItems: number
  totalPages: number
}

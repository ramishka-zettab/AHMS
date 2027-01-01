/** One medicine line as it is being typed; the limits are the server's (PrescriptionRequest). */
import type { Medicine, PrescriptionLine } from './api'

export const DOSE_MAX = 200
export const MAX_LINES = 50
const DAYS = /^\d{1,5}$/
const QTY = /^\d{1,9}(\.\d{1,3})?$/

export interface LineDraft {
  /** Keeps a card with its line when another one is removed. */
  key: number
  itemId: number | null
  dose: string
  frequencyCode: string | null
  whenCode: string | null
  days: string
  qty: string
}

let lineKey = 0
export const blankLine = (): LineDraft => ({
  key: ++lineKey,
  itemId: null,
  dose: '',
  frequencyCode: null,
  whenCode: null,
  days: '',
  qty: '',
})

export const validDays = (text: string) => DAYS.test(text.trim()) && Number(text) > 0
export const validQty = (text: string) => QTY.test(text.trim()) && Number(text) > 0

export const validLine = (line: LineDraft) =>
  line.itemId !== null && line.dose.trim() !== '' && validDays(line.days) && validQty(line.qty)

export const toRequestLine = (line: LineDraft): PrescriptionLine => ({
  itemId: line.itemId!,
  dose: line.dose.trim(),
  frequencyCode: line.frequencyCode,
  whenCode: line.whenCode,
  days: Number(line.days),
  qty: Number(line.qty),
})

/** The server decides the route the same way. */
export const isExternal = (line: LineDraft, medicine: Medicine | undefined) =>
  line.whenCode === 'EXTERNAL_ONLY' || !!medicine?.externalOnly

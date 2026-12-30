import { HOSPITAL_TIME_ZONE } from '../../core/i18n/formats'
import type { NewPrice } from './api'

/** The same limits as the API's request records. */
export const NAME_MAX = 200
export const REASON_MAX = 500
const AMOUNT = /^\d{1,12}(\.\d{1,2})?$/

export interface PriceDraft {
  amount: string
  effectiveFrom: string
  reason: string
}

/** Today's date in the hospital, as a date input holds it. */
export const hospitalToday = () =>
  new Intl.DateTimeFormat('en-CA', { timeZone: HOSPITAL_TIME_ZONE }).format(new Date())

export const emptyPrice = (): PriceDraft => ({
  amount: '',
  effectiveFrom: hospitalToday(),
  reason: '',
})

/** The request body, or the message key of each field that would be refused. */
export function readPrice(draft: PriceDraft): { price?: NewPrice; errors: Record<string, string> } {
  const errors: Record<string, string> = {}
  const amount = draft.amount.trim()
  const reason = draft.reason.trim()
  if (!amount) errors.amount = 'validation.NotBlank'
  else if (!AMOUNT.test(amount)) errors.amount = 'validation.Digits'
  if (!draft.effectiveFrom) errors.effectiveFrom = 'validation.NotBlank'
  else if (draft.effectiveFrom < hospitalToday()) errors.effectiveFrom = 'validation.PastDate'
  if (!reason) errors.reason = 'validation.NotBlank'
  if (Object.keys(errors).length) return { errors }
  return { price: { amount: Number(amount), effectiveFrom: draft.effectiveFrom, reason }, errors }
}

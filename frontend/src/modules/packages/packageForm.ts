import type { LocaleCode } from '../../core/i18n'
import type { PackageInput, TreatmentPackage } from './api'

/** The same limits as the API's request records. */
export const NAME_MAX = 200
export const PID_MAX = 60
export const REASON_MAX = 500
export const DAYS = { min: 1, max: 365 }
export const SESSIONS = { min: 1, max: 999 }
const WHOLE = /^\d{1,3}$/

export interface PackageDraft {
  nameEn: string
  nameSi: string
  nameTa: string
  days: string
  sessions: string
  priceItemId: number | null
  active: boolean
}

export const draftOf = (row: TreatmentPackage | null): PackageDraft => ({
  nameEn: row?.nameEn ?? '',
  nameSi: row?.nameSi ?? '',
  nameTa: row?.nameTa ?? '',
  days: String(row?.days ?? ''),
  sessions: String(row?.sessions ?? ''),
  priceItemId: row?.priceItemId ?? null,
  active: row?.active ?? true,
})

/** A name in the screen's language, or the English one where it has none. */
export const nameIn = (
  lang: LocaleCode,
  row: { nameEn: string; nameSi: string | null; nameTa: string | null },
): string => ({ en: row.nameEn, si: row.nameSi, ta: row.nameTa })[lang] || row.nameEn

function wholeNumberError(text: string, range: { min: number; max: number }): string | null {
  if (!text) return 'validation.NotBlank'
  if (!WHOLE.test(text)) return 'validation.Digits'
  return Number(text) < range.min || Number(text) > range.max ? 'validation.Range' : null
}

/** The request body, or the message key of each field that would be refused. */
export function readPackage(draft: PackageDraft): {
  input?: PackageInput
  errors: Record<string, string>
} {
  const nameEn = draft.nameEn.trim()
  const days = draft.days.trim()
  const sessions = draft.sessions.trim()
  const { priceItemId } = draft
  const found: Record<string, string | null> = {
    nameEn: nameEn ? null : 'validation.NotBlank',
    days: wholeNumberError(days, DAYS),
    sessions: wholeNumberError(sessions, SESSIONS),
    priceItemId: priceItemId === null ? 'validation.NotBlank' : null,
  }
  const errors = Object.fromEntries(
    Object.entries(found).filter((entry): entry is [string, string] => entry[1] !== null),
  )
  if (Object.keys(errors).length || priceItemId === null) return { errors }
  return {
    errors,
    input: {
      nameEn,
      nameSi: draft.nameSi.trim() || null,
      nameTa: draft.nameTa.trim() || null,
      days: Number(days),
      sessions: Number(sessions),
      priceItemId,
      active: draft.active,
    },
  }
}

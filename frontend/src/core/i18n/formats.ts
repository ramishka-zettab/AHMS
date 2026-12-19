import type { LocaleCode } from './index'

/** Wall-clock time in the hospital. The server stores UTC; screens show Colombo time. */
export const HOSPITAL_TIME_ZONE = 'Asia/Colombo'
const CURRENCY = 'LKR'

/** Sri Lankan regional variant of each UI language, so separators and symbols follow local use. */
const INTL_TAGS: Record<LocaleCode, string> = { en: 'en-LK', si: 'si-LK', ta: 'ta-LK' }

type DateInput = Date | string | number

export function formatDate(value: DateInput, locale: LocaleCode): string {
  return new Intl.DateTimeFormat(INTL_TAGS[locale], {
    dateStyle: 'medium',
    timeZone: HOSPITAL_TIME_ZONE,
  }).format(new Date(value))
}

export function formatDateTime(value: DateInput, locale: LocaleCode): string {
  return new Intl.DateTimeFormat(INTL_TAGS[locale], {
    dateStyle: 'medium',
    timeStyle: 'short',
    timeZone: HOSPITAL_TIME_ZONE,
  }).format(new Date(value))
}

export function formatNumber(value: number, locale: LocaleCode): string {
  return new Intl.NumberFormat(INTL_TAGS[locale]).format(value)
}

/** Money is shown with exactly two decimals, as the API sends it (see docs/api/conventions.md). */
export function formatLkr(value: number, locale: LocaleCode): string {
  return new Intl.NumberFormat(INTL_TAGS[locale], {
    style: 'currency',
    currency: CURRENCY,
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(value)
}

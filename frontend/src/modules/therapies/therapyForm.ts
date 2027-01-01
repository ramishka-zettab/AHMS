import type { Therapy, TherapyInput } from './api'

/** The same limits as the API's request record. */
export const NAME_MAX = 200
export const MINUTES = { min: 10, max: 180 }
export const STAFF = { min: 1, max: 4 }
export const TEMPERATURE_MAX = 100
const WHOLE = /^\d{1,3}$/
const ONE_DECIMAL = /^\d{1,3}(\.\d)?$/

export interface TherapyDraft {
  nameEn: string
  nameSi: string
  nameTa: string
  durationMinutes: string
  roomType: string | null
  staffCount: string
  priceItemId: number | null
  defaultOil: string | null
  defaultTemperatureC: string
  usesHeat: boolean
  active: boolean
}

export const draftOf = (therapy: Therapy | null): TherapyDraft => ({
  nameEn: therapy?.nameEn ?? '',
  nameSi: therapy?.nameSi ?? '',
  nameTa: therapy?.nameTa ?? '',
  durationMinutes: String(therapy?.durationMinutes ?? ''),
  roomType: therapy?.roomType ?? null,
  staffCount: String(therapy?.staffCount ?? ''),
  priceItemId: therapy?.priceItemId ?? null,
  defaultOil: therapy?.defaultOil ?? null,
  defaultTemperatureC: String(therapy?.defaultTemperatureC ?? ''),
  usesHeat: therapy?.usesHeat ?? false,
  active: therapy?.active ?? true,
})

function wholeNumberError(text: string, range: { min: number; max: number }): string | null {
  if (!text) return 'validation.NotBlank'
  if (!WHOLE.test(text)) return 'validation.Digits'
  return Number(text) < range.min || Number(text) > range.max ? 'validation.Range' : null
}

function temperatureError(text: string): string | null {
  if (!text) return null
  if (!ONE_DECIMAL.test(text)) return 'validation.Digits'
  return Number(text) <= 0 || Number(text) > TEMPERATURE_MAX ? 'validation.Range' : null
}

/** The request body, or the message key of each field that would be refused. */
export function readTherapy(draft: TherapyDraft): {
  therapy?: TherapyInput
  errors: Record<string, string>
} {
  const nameEn = draft.nameEn.trim()
  const minutes = draft.durationMinutes.trim()
  const staff = draft.staffCount.trim()
  const temperature = draft.defaultTemperatureC.trim()
  const { roomType, priceItemId } = draft
  const found: Record<string, string | null> = {
    nameEn: nameEn ? null : 'validation.NotBlank',
    durationMinutes: wholeNumberError(minutes, MINUTES),
    roomType: roomType ? null : 'validation.NotBlank',
    staffCount: wholeNumberError(staff, STAFF),
    priceItemId: priceItemId === null ? 'validation.NotBlank' : null,
    defaultTemperatureC: temperatureError(temperature),
  }
  const errors = Object.fromEntries(
    Object.entries(found).filter((entry): entry is [string, string] => entry[1] !== null),
  )
  if (Object.keys(errors).length || !roomType || priceItemId === null) return { errors }
  return {
    errors,
    therapy: {
      nameEn,
      nameSi: draft.nameSi.trim() || null,
      nameTa: draft.nameTa.trim() || null,
      durationMinutes: Number(minutes),
      roomType,
      staffCount: Number(staff),
      priceItemId,
      defaultOil: draft.defaultOil || null,
      defaultTemperatureC: temperature ? Number(temperature) : null,
      usesHeat: draft.usesHeat,
      active: draft.active,
    },
  }
}

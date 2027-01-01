import type { Frequency, PlanInput, PlanVersion } from './api'

/** The same limits as the API's request record. */
export const DAY = { min: 1, max: 365 }
export const LINES_MAX = 50
const WHOLE = /^\d{1,3}$/

export interface LineDraft {
  therapyId: number | null
  fromDay: string
  toDay: string
  frequency: Frequency
  time: string
}

export interface PlanDraft {
  startDate: string
  entitlementId: number | null
  lines: LineDraft[]
}

export const newLine = (): LineDraft => ({
  therapyId: null,
  fromDay: '1',
  toDay: '',
  frequency: 'DAILY',
  time: '',
})

/** The server sends seconds too. */
export const shortTime = (time: string) => time.slice(0, 5)

export const draftOf = (version: PlanVersion | null, today: string): PlanDraft => ({
  startDate: version?.startDate ?? today,
  entitlementId: version?.entitlementId ?? null,
  lines: version?.lines.map((line) => ({
    therapyId: line.therapyId,
    fromDay: String(line.fromDay),
    toDay: String(line.toDay),
    frequency: line.frequency,
    time: shortTime(line.time),
  })) ?? [newLine()],
})

function dayError(text: string): string | null {
  if (!text) return 'validation.NotBlank'
  if (!WHOLE.test(text)) return 'validation.Digits'
  return Number(text) < DAY.min || Number(text) > DAY.max ? 'validation.Range' : null
}

/** The request body, or the message key of each field that would be refused, named as the server names them. */
export function readPlan(draft: PlanDraft): { plan?: PlanInput; errors: Record<string, string> } {
  const errors: Record<string, string> = {}
  const say = (field: string, key: string | null) => {
    if (key) errors[field] = key
  }
  say('plan.startDate', draft.startDate ? null : 'validation.NotBlank')
  say('plan.lines', draft.lines.length ? null : 'validation.NotEmpty')
  const lines = draft.lines.map((line, i) => {
    const at = `plan.lines[${i}]`
    const from = line.fromDay.trim()
    const to = line.toDay.trim()
    const wrongOrder = !dayError(from) && Number(to) < Number(from) ? 'validation.DayOrder' : null
    say(`${at}.therapyId`, line.therapyId === null ? 'validation.NotBlank' : null)
    say(`${at}.fromDay`, dayError(from))
    say(`${at}.toDay`, dayError(to) ?? wrongOrder)
    say(`${at}.time`, line.time ? null : 'validation.NotBlank')
    return {
      therapyId: line.therapyId ?? 0,
      fromDay: Number(from),
      toDay: Number(to),
      frequency: line.frequency,
      time: line.time,
    }
  })
  if (Object.keys(errors).length) return { errors }
  return {
    errors,
    plan: { startDate: draft.startDate, entitlementId: draft.entitlementId, lines },
  }
}

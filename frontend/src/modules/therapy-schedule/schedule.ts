import type { LocaleCode } from '../../core/i18n'
import { nameIn } from '../packages/packageForm'
import { shortTime } from '../treatment-plans/planForm'
import type { ScheduleDay, Session, SessionStatus } from './api'

export type View = 'room' | 'therapist'

export const STATUS_COLORS: Record<SessionStatus, string | undefined> = {
  SCHEDULED: 'primary',
  IN_PROGRESS: 'info',
  DONE: 'success',
  PARTIAL: 'warning',
  SKIPPED: undefined,
  CANCELLED: undefined,
  NO_SHOW: undefined,
}
const NOT_HAPPENING: SessionStatus[] = ['SKIPPED', 'CANCELLED', 'NO_SHOW']

export const therapyName = (
  lang: LocaleCode,
  row: { therapyNameEn: string; therapyNameSi: string | null; therapyNameTa: string | null },
) =>
  nameIn(lang, { nameEn: row.therapyNameEn, nameSi: row.therapyNameSi, nameTa: row.therapyNameTa })

/** A day some days from another, as yyyy-MM-dd. */
export function plusDays(date: string, days: number): string {
  const day = new Date(`${date}T00:00:00Z`)
  day.setUTCDate(day.getUTCDate() + days)
  return day.toISOString().slice(0, 10)
}

const uses = (session: Session, view: View, id: number) =>
  view === 'room' ? session.roomId === id : session.therapistIds.includes(id)

/** The rooms or therapists in use, and a retired one that still has a session this day. */
export function columns(
  day: ScheduleDay,
  view: View,
): { id: number; name: string; active: boolean }[] {
  const all = view === 'room' ? day.rooms : day.therapists
  return all.filter((c) => c.active || day.sessions.some((s) => uses(s, view, c.id)))
}

/** The slot times, and the start of any session booked before the slot times were changed. */
export const rowsOf = (day: ScheduleDay): string[] =>
  [...new Set([...day.slotTimes, ...day.sessions.map((s) => s.time)].map(shortTime))].sort()

export interface Cell {
  /** The sessions that start here. */
  starting: Session[]
  /** An earlier session, or the buffer after it, still takes this time. */
  taken: boolean
  /** A new session may start here; the server has the last word. */
  free: boolean
}

export function cellOf(day: ScheduleDay, view: View, id: number, time: string): Cell {
  const mine = day.sessions.filter((s) => uses(s, view, id))
  const happening = mine.filter((s) => !NOT_HAPPENING.includes(s.status))
  const starting = mine.filter((s) => shortTime(s.time) === time)
  const taken = happening.some((s) => shortTime(s.time) < time && shortTime(s.freeFrom) > time)
  const busy = taken || starting.some((s) => happening.includes(s))
  return { starting, taken, free: !busy && day.slotTimes.some((slot) => shortTime(slot) === time) }
}

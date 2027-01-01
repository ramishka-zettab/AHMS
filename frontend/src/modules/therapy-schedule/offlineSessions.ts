/**
 * What "My sessions" does without a connection (AHMS-69): it reads the sessions kept on this computer, adds what was
 * recorded here and not yet sent, and checks the blood pressure against the kept settings. The server checks again.
 */
import { getRecord, putRecord } from '../../core/offline/localStore'
import { waitingEntries } from '../../core/offline/outbox'
import type { MySession, SessionEnd, SessionStart } from './api'

export const START = 'treatment.session-start'
export const END = 'treatment.session-end'

/** A session as shown; `waiting` when its last step is saved here only. */
export type ShownSession = MySession & { waiting?: boolean }

interface KeptDay {
  date: string
  sessions: MySession[]
}
/** What a step changes on a session. */
export type Step = Pick<MySession, 'status' | 'reasonCode'>

/** The sessions of a day as last received, or null when this computer does not hold that day. */
export async function storedSessions(date: string): Promise<MySession[] | null> {
  const days = await getRecord<KeptDay[] | null>('snapshot', 'therapySessions')
  return days?.find((day) => day.date === date)?.sessions ?? null
}

/**
 * Keeps what the server just said about a kept day, so that losing the connection never brings back an older state of a
 * session, such as one already started. Needs the store open.
 */
export async function keepSessions(
  date: string,
  change: (sessions: MySession[]) => MySession[],
): Promise<void> {
  try {
    const days = await getRecord<KeptDay[] | null>('snapshot', 'therapySessions')
    if (!days?.some((day) => day.date === date)) return
    await putRecord(
      'snapshot',
      'therapySessions',
      days.map((day) => (day.date === date ? { ...day, sessions: change(day.sessions) } : day)),
    )
  } catch {
    // The store was closed meanwhile; the next pull brings the list.
  }
}

/** The sessions with the steps saved here and not yet sent. */
export async function withWaiting(sessions: MySession[]): Promise<ShownSession[]> {
  const started = await waitingEntries<SessionStart & { sessionId: number }>(START)
  const ended = await waitingEntries<SessionEnd & { sessionId: number }>(END)
  return sessions.map((session) => {
    const end = ended.find((entry) => entry.payload.sessionId === session.id)?.payload
    if (end) return { ...session, status: end.outcome, reasonCode: end.reasonCode, waiting: true }
    if (started.some((entry) => entry.payload.sessionId === session.id))
      return { ...session, status: 'IN_PROGRESS', waiting: true }
    return session
  })
}

/** Why a heat therapy may not start at this blood pressure, as a message key, or null. */
export async function heatProblem(systolic: number, diastolic: number): Promise<string | null> {
  const settings =
    (await getRecord<{ key: string; value: string | null }[]>('snapshot', 'settings')) ?? []
  const limit = (name: string) =>
    Number(settings.find((s) => s.key === `ward.heat_bp_${name}`)?.value ?? NaN)
  const limits = ['systolic_min', 'systolic_max', 'diastolic_min', 'diastolic_max'].map(limit)
  if (limits.some(Number.isNaN)) return 'validation.BpWindowNotSet'
  const [systolicMin, systolicMax, diastolicMin, diastolicMax] = limits as [
    number,
    number,
    number,
    number,
  ]
  const inside =
    systolic >= systolicMin &&
    systolic <= systolicMax &&
    diastolic >= diastolicMin &&
    diastolic <= diastolicMax
  return inside ? null : 'validation.BpOutsideWindow'
}

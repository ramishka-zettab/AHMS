/** What the sign-in and refresh endpoints return (see docs/api/conventions.md, "Sign-in contract"). */
export interface SessionRole {
  code: string
  name: string
}

export interface SessionUser {
  id: string
  username: string
  displayName: string
  roles: SessionRole[]
  /** Permission keys the user holds through all roles, for example `patient.view`. */
  permissions: string[]
  /** Those of them held only in the narrowed ("limited") form, which some screens' data refuses. */
  limitedPermissions?: string[]
  /** Idle-lock timeout from the server setting; the default applies when absent. */
  idleTimeoutSeconds?: number
  /** A second sign-in step applies to this user but is not set up. There is no screen for it yet. */
  mfaRequired?: boolean
}

/** How the server holds a locked session: `DISPLAY` may still read the waiting-room screen. */
export type LockState = 'LOCKED' | 'DISPLAY'

export interface SessionResponse {
  accessToken: string
  refreshToken: string
  user: SessionUser
  /** Null or absent while the session is unlocked. */
  lock?: LockState | null
  /** How long until the server ends this sign-in, however much it is used. */
  sessionSecondsLeft?: number
}

/** Why the lock screen came up, so it can say so. */
export type LockReason = 'idle' | 'reload' | 'reconnect' | 'ended'

/** Idle lock default, from the hospital's answer to Q4 (15 minutes). The server setting wins when sent. */
export const DEFAULT_IDLE_TIMEOUT_SECONDS = 900

// The refresh token lives in sessionStorage: it survives a page reload but not closing the tab.
// The access token and the password are only ever held in memory.
const REFRESH_TOKEN_KEY = 'ahms.refreshToken'
const LOCKED_KEY = 'ahms.locked'
const LOCK_REASON_KEY = 'ahms.lockReason'

function read(key: string): string | null {
  try {
    return sessionStorage.getItem(key)
  } catch {
    return null
  }
}
function write(key: string, value: string | null) {
  try {
    if (value === null) sessionStorage.removeItem(key)
    else sessionStorage.setItem(key, value)
  } catch {
    // Storage unavailable: the session then simply does not survive a reload.
  }
}

export const savedSession = {
  refreshToken: () => read(REFRESH_TOKEN_KEY),
  locked: () => read(LOCKED_KEY) !== null,
  waitingRoom: () => read(LOCKED_KEY) === 'display',
  lockReason(): LockReason {
    const saved = read(LOCK_REASON_KEY)
    return saved === 'reload' || saved === 'reconnect' || saved === 'ended' ? saved : 'idle'
  },
  saveRefreshToken: (token: string | null) => write(REFRESH_TOKEN_KEY, token),
  saveLocked(locked: boolean, waitingRoom = false, reason: LockReason = 'idle') {
    write(LOCKED_KEY, locked ? (waitingRoom ? 'display' : '1') : null)
    write(LOCK_REASON_KEY, locked && reason !== 'idle' ? reason : null)
  },
  clear() {
    write(REFRESH_TOKEN_KEY, null)
    write(LOCKED_KEY, null)
    write(LOCK_REASON_KEY, null)
  },
}

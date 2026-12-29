import { ApiRequestError, NETWORK_ERROR } from '../http/apiError'
import { createHttpClient } from '../http/client'
import type { SessionResponse } from './session'

// A client with no refresh handler: a 401 on these calls is the answer, never a reason to refresh.
const http = () => createHttpClient(__API_BASE_URL__)
const AUTH_CALL = { skipAuthRefresh: true } as const

/**
 * A captive portal or a wrong proxy can answer with a success that is not from this server. That counts as no
 * answer, so an open session is kept and nothing is filled in from it.
 */
function asSession(data: SessionResponse): SessionResponse {
  if (typeof data?.accessToken === 'string' && typeof data.refreshToken === 'string' && data.user) {
    return data
  }
  throw new ApiRequestError(0, NETWORK_ERROR)
}

/** After this long a sign-in or renewal counts as unanswered, so a server that hangs does not keep people out. */
export const LOGIN_TIMEOUT_MS = 15_000

export async function login(username: string, password: string): Promise<SessionResponse> {
  const { data } = await http().post<SessionResponse>(
    '/api/v1/auth/login',
    { username, password },
    { ...AUTH_CALL, timeout: LOGIN_TIMEOUT_MS },
  )
  return asSession(data)
}

const PROBE_TIMEOUT_MS = 10_000

/**
 * Asks whether the server can be reached. No controller serves this path and the call carries no token, so a
 * reachable server refuses it, and nothing counts as contact for any session.
 */
export async function probe(): Promise<void> {
  await http().get('/api/v1/auth/probe', { ...AUTH_CALL, timeout: PROBE_TIMEOUT_MS })
}

export async function refresh(refreshToken: string): Promise<SessionResponse> {
  const { data } = await http().post<SessionResponse>(
    '/api/v1/auth/refresh',
    { refreshToken },
    { ...AUTH_CALL, timeout: LOGIN_TIMEOUT_MS },
  )
  return asSession(data)
}

/** Tells the server the session is locked. `waitingRoom` keeps the waiting-room screen readable. */
export async function lock(refreshToken: string, waitingRoom: boolean): Promise<void> {
  await http().post('/api/v1/auth/lock', { refreshToken, waitingRoom }, AUTH_CALL)
}

export async function logout(refreshToken: string): Promise<void> {
  await http().post('/api/v1/auth/logout', { refreshToken }, AUTH_CALL)
}

/** Sets a new password with the one-time token from an administrator's reset link. */
export async function passwordReset(token: string, newPassword: string): Promise<void> {
  await http().post('/api/v1/auth/password-reset', { token, newPassword }, AUTH_CALL)
}

import { createHttpClient } from '../http/client'
import type { SessionResponse } from './session'

// A client with no refresh handler: a 401 on these calls is the answer, never a reason to refresh.
const http = () => createHttpClient(__API_BASE_URL__)
const AUTH_CALL = { skipAuthRefresh: true } as const

export async function login(username: string, password: string): Promise<SessionResponse> {
  const { data } = await http().post<SessionResponse>(
    '/api/v1/auth/login',
    { username, password },
    AUTH_CALL,
  )
  return data
}

export async function refresh(refreshToken: string): Promise<SessionResponse> {
  const { data } = await http().post<SessionResponse>(
    '/api/v1/auth/refresh',
    { refreshToken },
    AUTH_CALL,
  )
  return data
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

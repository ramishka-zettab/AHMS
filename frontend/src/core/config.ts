import { createHttpClient } from './http/client'
import { useAuthStore } from './auth/authStore'

export const apiBaseUrl: string = __API_BASE_URL__

/**
 * The app's HTTP client. It reads the token at request time, so sign-in needs no re-wiring, and a 401
 * renews the session once and retries the request.
 */
export function createAppHttpClient() {
  return createHttpClient(
    apiBaseUrl,
    () => useAuthStore().accessToken,
    () => useAuthStore().refresh(),
  )
}

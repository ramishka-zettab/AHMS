import { createHttpClient } from './http/client'
import { useAuthStore } from './auth/authStore'

export const apiBaseUrl: string = __API_BASE_URL__

/** The app's HTTP client. It reads the token at request time, so sign-in needs no re-wiring. */
export function createAppHttpClient() {
  return createHttpClient(apiBaseUrl, () => useAuthStore().accessToken)
}

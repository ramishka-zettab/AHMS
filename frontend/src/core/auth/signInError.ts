import { ApiRequestError } from '../http/apiError'

const UNAUTHORIZED = 401

/** The locale key to show for a failed sign-in or unlock. Never reveals which half (user or password) was wrong. */
export function signInErrorKey(error: unknown, hasKey: (key: string) => boolean): string {
  if (!(error instanceof ApiRequestError)) return 'error.unknown'
  if (error.status === UNAUTHORIZED) return 'auth.error.invalid'
  return hasKey(error.apiError.messageKey)
    ? error.apiError.messageKey
    : error.apiError.code === 'NETWORK_ERROR'
      ? 'error.network'
      : 'error.unknown'
}

/** Only same-site paths are followed after sign-in; anything else (another site, `//host`) goes home. */
export function safeRedirect(target: unknown): string {
  return typeof target === 'string' && /^\/(?![/\\])/.test(target) ? target : '/'
}

import { ApiRequestError } from '../../core/http/apiError'

const BAD_REQUEST = 400
const FORBIDDEN = 403
const CONFLICT = 409

export const isConflict = (error: unknown) =>
  error instanceof ApiRequestError && error.status === CONFLICT

/** The locale key of the screen-level message for a failed settings request. */
export function errorKey(error: unknown): string {
  if (!(error instanceof ApiRequestError)) return 'error.unknown'
  if (error.status === FORBIDDEN) return 'error.http.403'
  if (error.status === CONFLICT) return 'error.http.409'
  if (error.status === BAD_REQUEST) return 'error.validation'
  if (error.apiError.code === 'NETWORK_ERROR') return 'error.network'
  return 'error.unknown'
}

/** The server's per-field errors by setting key; an unknown message key becomes `validation.invalid`. */
export function fieldErrorKeys(
  error: unknown,
  hasKey: (key: string) => boolean,
): Record<string, string> {
  if (!(error instanceof ApiRequestError)) return {}
  return Object.fromEntries(
    error.apiError.fieldErrors.map((issue) => [
      issue.field,
      hasKey(issue.messageKey) ? issue.messageKey : 'validation.invalid',
    ]),
  )
}

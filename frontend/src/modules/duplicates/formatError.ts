import { ApiRequestError } from '../../core/http/apiError'

const BAD_REQUEST = 400
const FORBIDDEN = 403
export const CONFLICT = 409

/** The locale key to show for a failed load or decision in the duplicate review queue. */
export function duplicateErrorKey(error: unknown): string {
  if (!(error instanceof ApiRequestError)) return 'error.unknown'
  if (error.status === FORBIDDEN) return 'error.http.403'
  if (error.status === CONFLICT) return 'duplicates.conflict'
  if (error.apiError.code === 'NETWORK_ERROR') return 'error.network'
  if (error.status === BAD_REQUEST) return 'validation.invalid'
  return 'error.unknown'
}

export const isConflict = (error: unknown): boolean =>
  error instanceof ApiRequestError && error.status === CONFLICT

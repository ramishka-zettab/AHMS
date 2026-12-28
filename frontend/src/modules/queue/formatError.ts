import { ApiRequestError } from '../../core/http/apiError'

const FORBIDDEN = 403
const CONFLICT = 409

/** The locale key to show for a failed load or action on the queue. */
export function queueErrorKey(error: unknown): string {
  if (!(error instanceof ApiRequestError)) return 'error.unknown'
  if (error.status === FORBIDDEN) return 'error.http.403'
  if (error.status === CONFLICT) return 'queue.conflict'
  if (error.apiError.code === 'NETWORK_ERROR') return 'error.network'
  return 'error.unknown'
}

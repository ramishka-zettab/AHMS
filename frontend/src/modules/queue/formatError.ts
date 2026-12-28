import { ApiRequestError } from '../../core/http/apiError'

const BAD_REQUEST = 400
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

/** Check-in is refused for its own reasons, which have nothing to do with the queue having moved. */
export function checkInErrorKey(error: unknown): string {
  if (error instanceof ApiRequestError && error.status === CONFLICT) return 'queue.checkInRefused'
  if (error instanceof ApiRequestError && error.status === BAD_REQUEST) {
    return 'queue.checkInUnavailable'
  }
  return queueErrorKey(error)
}

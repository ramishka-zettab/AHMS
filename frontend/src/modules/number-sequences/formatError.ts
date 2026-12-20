import { ApiRequestError } from '../../core/http/apiError'

const BAD_REQUEST = 400
const FORBIDDEN = 403
const FORMAT_FIELD = 'format'

/**
 * The locale key to show for a failed preview or save of a number format. A server key the locale files
 * do not have falls back to `validation.invalid`.
 */
export function formatErrorKey(error: unknown, hasKey: (key: string) => boolean): string {
  if (!(error instanceof ApiRequestError)) return 'error.unknown'
  if (error.status === FORBIDDEN) return 'error.http.403'
  if (error.apiError.code === 'NETWORK_ERROR') return 'error.network'
  if (error.status === BAD_REQUEST) {
    const issue = error.apiError.fieldErrors.find((f) => f.field === FORMAT_FIELD)
    return issue && hasKey(issue.messageKey) ? issue.messageKey : 'validation.invalid'
  }
  return 'error.unknown'
}

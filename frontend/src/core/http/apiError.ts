/** The backend's single error body. See docs/api/conventions.md. */
export interface FieldIssue {
  field: string
  messageKey: string
}

export interface ApiError {
  code: string
  messageKey: string
  fieldErrors: FieldIssue[]
  traceId: string
}

export const NETWORK_ERROR: ApiError = {
  code: 'NETWORK_ERROR',
  messageKey: 'error.network',
  fieldErrors: [],
  traceId: '',
}

export const UNKNOWN_ERROR: ApiError = {
  code: 'UNKNOWN_ERROR',
  messageKey: 'error.unknown',
  fieldErrors: [],
  traceId: '',
}

export function isApiError(value: unknown): value is ApiError {
  if (typeof value !== 'object' || value === null) return false
  const body = value as Record<string, unknown>
  return (
    typeof body.code === 'string' &&
    typeof body.messageKey === 'string' &&
    typeof body.traceId === 'string' &&
    Array.isArray(body.fieldErrors)
  )
}

/** What every failed request throws, so screens handle one shape whatever went wrong. */
export class ApiRequestError extends Error {
  readonly status: number
  readonly apiError: ApiError

  constructor(status: number, apiError: ApiError) {
    super(apiError.code)
    this.name = 'ApiRequestError'
    this.status = status
    this.apiError = apiError
  }
}

/** No answer at all, or a proxy saying the server cannot be reached. A server error is an answer. */
const NO_ANSWER = [0, 502, 503, 504]

/** Whether work that can be done offline should be saved here instead. */
export const unanswered = (e: unknown) =>
  e instanceof ApiRequestError && NO_ANSWER.includes(e.status)

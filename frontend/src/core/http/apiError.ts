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

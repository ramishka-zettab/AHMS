import { describe, expect, it } from 'vitest'
import {
  ApiRequestError,
  NETWORK_ERROR,
  UNKNOWN_ERROR,
  type ApiError,
} from '../../core/http/apiError'
import { formatErrorKey } from './formatError'

const has = (key: string) => key.startsWith('validation.') || key.startsWith('error.')

function failure(status: number, apiError: Partial<ApiError>) {
  return new ApiRequestError(status, { ...UNKNOWN_ERROR, ...apiError })
}

describe('formatErrorKey', () => {
  it('uses the key of the format field error', () => {
    const e = failure(400, {
      code: 'VALIDATION_FAILED',
      fieldErrors: [{ field: 'format', messageKey: 'validation.NumberFormatYearRequired' }],
    })
    expect(formatErrorKey(e, has)).toBe('validation.NumberFormatYearRequired')
  })

  it('falls back to validation.invalid for a key the locale files do not have', () => {
    const e = failure(400, { fieldErrors: [{ field: 'format', messageKey: 'validation.Nope' }] })
    expect(formatErrorKey(e, (k) => k === 'validation.invalid')).toBe('validation.invalid')
  })

  it('falls back to validation.invalid for a 400 without a format field error', () => {
    expect(formatErrorKey(failure(400, {}), has)).toBe('validation.invalid')
  })

  it('maps 403, network and everything else', () => {
    expect(formatErrorKey(failure(403, {}), has)).toBe('error.http.403')
    expect(formatErrorKey(new ApiRequestError(0, NETWORK_ERROR), has)).toBe('error.network')
    expect(formatErrorKey(failure(500, {}), has)).toBe('error.unknown')
    expect(formatErrorKey(new Error('x'), has)).toBe('error.unknown')
  })
})

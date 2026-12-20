import { describe, expect, it } from 'vitest'
import { ApiRequestError, NETWORK_ERROR, UNKNOWN_ERROR } from '../../core/http/apiError'
import { duplicateErrorKey, isConflict } from './formatError'

describe('duplicate review error keys', () => {
  it.each([
    [new ApiRequestError(409, UNKNOWN_ERROR), 'duplicates.conflict'],
    [new ApiRequestError(403, UNKNOWN_ERROR), 'error.http.403'],
    [new ApiRequestError(0, NETWORK_ERROR), 'error.network'],
    [new ApiRequestError(400, UNKNOWN_ERROR), 'validation.invalid'],
    [new ApiRequestError(500, UNKNOWN_ERROR), 'error.unknown'],
    [new Error('x'), 'error.unknown'],
  ])('maps %# to %s', (error, key) => {
    expect(duplicateErrorKey(error)).toBe(key)
  })

  it('recognises a conflict', () => {
    expect(isConflict(new ApiRequestError(409, UNKNOWN_ERROR))).toBe(true)
    expect(isConflict(new ApiRequestError(400, UNKNOWN_ERROR))).toBe(false)
  })
})

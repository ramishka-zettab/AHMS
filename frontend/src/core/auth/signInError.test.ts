import { describe, expect, it } from 'vitest'
import { ApiRequestError, NETWORK_ERROR } from '../http/apiError'
import { safeRedirect, signInErrorKey } from './signInError'

const err = (status: number, messageKey: string, code = 'X') =>
  new ApiRequestError(status, { code, messageKey, fieldErrors: [], traceId: '' })
const known = (key: string) => key === 'auth.locked'

describe('sign-in error text', () => {
  it('says wrong username or password for a 401', () => {
    expect(signInErrorKey(err(401, 'error.http.401'), known)).toBe('auth.error.invalid')
  })
  it('says the server cannot be reached for a network error', () => {
    expect(signInErrorKey(new ApiRequestError(0, NETWORK_ERROR), known)).toBe('error.network')
  })
  it('uses the server message key when the app can translate it', () => {
    expect(signInErrorKey(err(423, 'auth.locked'), known)).toBe('auth.locked')
  })
  it('falls back to a generic message for a key it cannot translate', () => {
    expect(signInErrorKey(err(500, 'error.mystery'), known)).toBe('error.unknown')
    expect(signInErrorKey(new Error('boom'), known)).toBe('error.unknown')
  })
})

describe('redirect after sign-in', () => {
  it.each(['/patients', '/admin/users?tab=1'])('follows the same-site path %s', (path) => {
    expect(safeRedirect(path)).toBe(path)
  })
  it.each([
    'https://evil.example',
    '//evil.example',
    '/\\evil.example',
    'patients',
    undefined,
    ['/x'],
  ])('ignores %s', (target) => {
    expect(safeRedirect(target)).toBe('/')
  })
})

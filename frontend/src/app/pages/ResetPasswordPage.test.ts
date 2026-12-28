import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as authApi from '../../core/auth/authApi'
import { ApiRequestError } from '../../core/http/apiError'
import { messages } from '../../core/i18n'
import { mountApp, testUser } from '../../test/mountApp'

vi.mock('../../core/auth/authApi')

const refused = (field: string, messageKey: string) =>
  new ApiRequestError(400, {
    code: 'VALIDATION_FAILED',
    messageKey: 'error.validation',
    fieldErrors: [{ field, messageKey }],
    traceId: '',
  })

type Wrapper = Awaited<ReturnType<typeof mountApp>>['wrapper']

async function submit(wrapper: Wrapper, password: string, repeat = password) {
  await wrapper.get('input[name="newPassword"]').setValue(password)
  await wrapper.get('input[name="repeatPassword"]').setValue(repeat)
  await wrapper.get('form').trigger('submit')
  await flushPromises()
}

describe('reset password page', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    sessionStorage.clear()
    document.body.innerHTML = ''
  })

  const open = (path = '/reset-password#token=one-time-token') => mountApp(path, null)

  it('opens without signing in and removes the token from the address', async () => {
    const { router } = await open()
    expect(router.currentRoute.value.name).toBe('reset-password')
    expect(router.currentRoute.value.fullPath).toBe('/reset-password')
    expect(authApi.refresh).not.toHaveBeenCalled()
  })

  it('sends the token and the new password, then offers to sign in', async () => {
    vi.mocked(authApi.passwordReset).mockResolvedValue(undefined)
    const { wrapper, router } = await open()
    await submit(wrapper, 'a-new-long-password')
    expect(authApi.passwordReset).toHaveBeenCalledWith('one-time-token', 'a-new-long-password')
    expect(wrapper.text()).toContain(messages.en.auth.reset.done)
    expect(wrapper.find('form').exists()).toBe(false)
    await wrapper.get('a.reset-sign-in').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('login')
  })

  it('never stores the token', async () => {
    await open()
    const stored = JSON.stringify({ ...sessionStorage }) + JSON.stringify({ ...localStorage })
    expect(stored).not.toContain('one-time-token')
  })

  it('clears a session held in this tab once the password is set', async () => {
    vi.mocked(authApi.passwordReset).mockResolvedValue(undefined)
    const { wrapper, auth } = await mountApp('/reset-password#token=t', testUser())
    await submit(wrapper, 'a-new-long-password')
    expect(auth.isSignedIn).toBe(false)
    expect(sessionStorage.getItem('ahms.refreshToken')).toBeNull()
  })

  it('does not send two passwords that differ', async () => {
    const { wrapper } = await open()
    await submit(wrapper, 'a-new-long-password', 'another-password')
    expect(authApi.passwordReset).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain(messages.en.auth.reset.mismatch)
  })

  it('shows the server answer for the password at the field', async () => {
    vi.mocked(authApi.passwordReset).mockRejectedValue(
      refused('newPassword', 'validation.PasswordTooShort'),
    )
    const { wrapper } = await open()
    await submit(wrapper, 'short')
    expect(wrapper.get('.v-input--error').text()).toContain(messages.en.validation.PasswordTooShort)
    expect(wrapper.find('form').exists()).toBe(true)
  })

  it('says the link is not valid any more when the server refuses the token', async () => {
    vi.mocked(authApi.passwordReset).mockRejectedValue(
      refused('token', 'validation.ResetLinkInvalid'),
    )
    const { wrapper } = await open()
    await submit(wrapper, 'a-new-long-password')
    expect(wrapper.get('[role="alert"].v-alert').text()).toContain(
      messages.en.validation.ResetLinkInvalid,
    )
    expect(wrapper.find('form').exists()).toBe(false)
  })

  it('shows the invalid-link message and no form without a token', async () => {
    const { wrapper } = await open('/reset-password')
    expect(wrapper.text()).toContain(messages.en.validation.ResetLinkInvalid)
    expect(wrapper.find('form').exists()).toBe(false)
  })
})

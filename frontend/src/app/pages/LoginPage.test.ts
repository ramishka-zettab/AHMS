import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as authApi from '../../core/auth/authApi'
import { ApiRequestError } from '../../core/http/apiError'
import { messages } from '../../core/i18n'
import { mountApp, testUser } from '../../test/mountApp'

vi.mock('../../core/auth/authApi')

async function signIn(wrapper: Awaited<ReturnType<typeof mountApp>>['wrapper']) {
  await wrapper.get('input[name="username"]').setValue('dr.perera')
  await wrapper.get('input[name="password"]').setValue('a-long-password')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
}

describe('login page', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    sessionStorage.clear()
    document.body.innerHTML = ''
  })

  it('signs in and goes to the screen the user first asked for', async () => {
    vi.mocked(authApi.login).mockResolvedValue({
      accessToken: 'a',
      refreshToken: 'r',
      user: testUser({ permissions: ['patient.view'] }),
    })
    const { wrapper, router } = await mountApp('/patients', null)
    await signIn(wrapper)
    expect(authApi.login).toHaveBeenCalledWith('dr.perera', 'a-long-password')
    expect(router.currentRoute.value.name).toBe('patients')
  })

  it('ignores a redirect that points to another site', async () => {
    vi.mocked(authApi.login).mockResolvedValue({
      accessToken: 'a',
      refreshToken: 'r',
      user: testUser(),
    })
    const { wrapper, router } = await mountApp('/login?redirect=//evil.example', null)
    await signIn(wrapper)
    expect(router.currentRoute.value.name).toBe('home')
  })

  it('shows "wrong username or password" and stays on the sign-in page', async () => {
    vi.mocked(authApi.login).mockRejectedValue(
      new ApiRequestError(401, {
        code: 'UNAUTHORIZED',
        messageKey: 'error.http.401',
        fieldErrors: [],
        traceId: '',
      }),
    )
    const { wrapper, router } = await mountApp('/login', null)
    await signIn(wrapper)
    expect(wrapper.get('.v-alert').text()).toContain(messages.en.auth.error.invalid)
    expect(router.currentRoute.value.name).toBe('login')
  })

  it('says who to ask when the password is forgotten', async () => {
    const { wrapper } = await mountApp('/login', null)
    expect(wrapper.text()).toContain(messages.en.auth.forgotPassword)
  })

  it('the sign-in page is open to everyone, even someone already signed in', async () => {
    const { router } = await mountApp('/login')
    expect(router.currentRoute.value.name).toBe('login')
  })
})

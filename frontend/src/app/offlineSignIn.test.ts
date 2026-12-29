import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as authApi from '../core/auth/authApi'
import { ApiRequestError, NETWORK_ERROR } from '../core/http/apiError'
import { messages } from '../core/i18n'
import { saveDevice } from '../core/offline/device'
import { closeVault, openVault, saveProfile } from '../core/offline/vault'
import { mountApp, testUser } from '../test/mountApp'
import { resetOfflineStore } from '../test/offline'

vi.mock('../core/auth/authApi')

const user = testUser({ permissions: ['patient.view'] })

async function signIn(
  wrapper: Awaited<ReturnType<typeof mountApp>>['wrapper'],
  username: string,
  password: string,
) {
  await wrapper.get('input[name="username"]').setValue(username)
  await wrapper.get('input[name="password"]').setValue(password)
  await wrapper.get('form').trigger('submit')
  await flushPromises()
}

describe('signing in on the sign-in page without the server', () => {
  beforeEach(async () => {
    vi.resetAllMocks()
    sessionStorage.clear()
    document.body.innerHTML = ''
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
    await openVault(user, 'pw')
    await saveProfile(user)
    closeVault()
    vi.mocked(authApi.login).mockRejectedValue(new ApiRequestError(0, NETWORK_ERROR))
  })

  it('opens the app with the cached permissions, which still guard the routes', async () => {
    const { wrapper, router, auth } = await mountApp('/login', null)
    await signIn(wrapper, 'test.user', 'pw')
    await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('home'))
    expect(auth.offline).toBe(true)

    await router.push('/patients')
    expect(router.currentRoute.value.name).toBe('patients')
    await router.push('/admin/users')
    expect(router.currentRoute.value.name).toBe('no-access')
    wrapper.unmount()
  })

  it('goes back to the sign-in page when signing out', async () => {
    const { wrapper, router, auth } = await mountApp('/login', null)
    await signIn(wrapper, 'test.user', 'pw')
    await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('home'))

    await auth.logout()

    await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('login'))
    wrapper.unmount()
  })

  it.each([
    ['someone.else', 'pw', 'offlineUnknownUser'],
    ['test.user', 'nope', 'offlinePassword'],
  ] as const)('says why %s with "%s" cannot sign in', async (username, password, key) => {
    const { wrapper, router } = await mountApp('/login', null)
    await signIn(wrapper, username, password)
    await vi.waitFor(() =>
      expect(wrapper.get('.v-alert').text()).toContain(messages.en.auth.error[key]),
    )
    expect(router.currentRoute.value.name).toBe('login')
    wrapper.unmount()
  })
})

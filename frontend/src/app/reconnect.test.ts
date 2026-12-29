import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as authApi from '../core/auth/authApi'
import { ApiRequestError, NETWORK_ERROR, UNKNOWN_ERROR } from '../core/http/apiError'
import { messages } from '../core/i18n'
import { saveDevice } from '../core/offline/device'
import { addEntry } from '../core/offline/outbox'
import * as uploadApi from '../core/offline/uploadApi'
import { closeVault, openVault, saveProfile } from '../core/offline/vault'
import { mountApp, testUser } from '../test/mountApp'
import { resetOfflineStore } from '../test/offline'

vi.mock('../core/auth/authApi')
vi.mock('../core/offline/uploadApi', async (original) => ({
  ...(await original<typeof uploadApi>()),
  sendChanges: vi.fn(),
}))

const user = testUser({ permissions: ['patient.create'] })
const overlay = () => document.body.querySelector('.lock-overlay')

describe('reconnecting an offline session in the app', () => {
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
    vi.mocked(authApi.login).mockRejectedValueOnce(new ApiRequestError(0, NETWORK_ERROR))
    vi.mocked(authApi.probe).mockRejectedValue(new ApiRequestError(401, UNKNOWN_ERROR))
    vi.mocked(uploadApi.sendChanges).mockResolvedValue({
      results: [{ seq: 1, status: 'APPLIED', code: null, entityId: 'P1', replayed: false }],
    })
  })

  it('keeps the form, and uploads only after the password', async () => {
    const { wrapper, router, auth } = await mountApp('/login', null)
    await auth.login('test.user', 'pw')
    await router.push('/dev/offline-sample')
    await vi.waitFor(() => expect(wrapper.find('input[name="firstName"]').exists()).toBe(true))
    await wrapper.get('input[name="firstName"]').setValue('Half typed')
    await addEntry({ entity: 'patient', type: 'patient.register', payload: {} })

    window.dispatchEvent(new Event('online'))
    await vi.waitFor(() => expect(overlay()).not.toBeNull())
    expect(overlay()!.textContent).toContain(
      messages.en.auth.lock.reconnect.replace('{name}', 'Test User'),
    )
    expect(uploadApi.sendChanges).not.toHaveBeenCalled()

    vi.mocked(authApi.login).mockResolvedValue({ accessToken: 'a', refreshToken: 'r', user })
    await auth.unlock('pw')
    await flushPromises()

    await vi.waitFor(() => expect(uploadApi.sendChanges).toHaveBeenCalledTimes(1))
    expect(wrapper.get<HTMLInputElement>('input[name="firstName"]').element.value).toBe(
      'Half typed',
    )
    wrapper.unmount()
  })
})

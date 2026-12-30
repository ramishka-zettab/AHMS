import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as accountApi from '../../core/auth/accountApi'
import { ApiRequestError } from '../../core/http/apiError'
import { messages } from '../../core/i18n'
import { isRegistered } from '../../core/offline/device'
import * as vault from '../../core/offline/vault'
import { mountApp, testUser } from '../../test/mountApp'

vi.mock('../../core/auth/accountApi')
vi.mock('../../core/offline/device')
vi.mock('../../core/offline/vault', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../core/offline/vault')>()),
  openVault: vi.fn(),
  changeVaultPassword: vi.fn(),
}))

const refused = (field: string, messageKey: string) =>
  new ApiRequestError(400, {
    code: 'VALIDATION_FAILED',
    messageKey: 'error.validation',
    fieldErrors: [{ field, messageKey }],
    traceId: '',
  })

type Wrapper = Awaited<ReturnType<typeof mountApp>>['wrapper']

async function submit(wrapper: Wrapper, next = 'a-new-long-password', repeat = next) {
  await wrapper.get('input[name="currentPassword"]').setValue('the-old-password')
  await wrapper.get('input[name="newPassword"]').setValue(next)
  await wrapper.get('input[name="repeatPassword"]').setValue(repeat)
  await wrapper.get('form').trigger('submit')
  await flushPromises()
}

describe('change password page', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    sessionStorage.clear()
    document.body.innerHTML = ''
    vi.mocked(isRegistered).mockResolvedValue(false)
  })

  const open = () => mountApp('/account/password', testUser())

  it('opens for a signed-in user without any permission', async () => {
    const { router } = await open()
    expect(router.currentRoute.value.name).toBe('change-password')
  })

  it('sends both passwords and says it is done', async () => {
    vi.mocked(accountApi.changePassword).mockResolvedValue(undefined)
    const { wrapper } = await open()
    await submit(wrapper)
    expect(accountApi.changePassword).toHaveBeenCalledWith(
      'the-old-password',
      'a-new-long-password',
    )
    expect(wrapper.text()).toContain(messages.en.auth.change.done)
  })

  it('does not send when the repeat differs', async () => {
    const { wrapper } = await open()
    await submit(wrapper, 'a-new-long-password', 'something-else')
    expect(accountApi.changePassword).not.toHaveBeenCalled()
  })

  it.each([
    ['currentPassword', 'validation.CurrentPasswordWrong', 'CurrentPasswordWrong'],
    ['newPassword', 'validation.PasswordTooShort', 'PasswordTooShort'],
  ] as const)('shows why %s was refused', async (field, key, name) => {
    vi.mocked(accountApi.changePassword).mockRejectedValue(refused(field, key))
    const { wrapper } = await open()
    await submit(wrapper)
    expect(wrapper.text()).toContain(messages.en.validation[name])
    expect(wrapper.find('form').exists()).toBe(true)
  })

  it('moves the store on this computer to the new password', async () => {
    vi.mocked(isRegistered).mockResolvedValue(true)
    vi.mocked(accountApi.changePassword).mockResolvedValue(undefined)
    const { wrapper } = await open()
    await submit(wrapper)
    expect(vault.changeVaultPassword).toHaveBeenCalledWith(
      'u1',
      'the-old-password',
      'a-new-long-password',
    )
  })

  it('opens a store that was closed with the new password, and leaves an open one alone', async () => {
    vi.mocked(isRegistered).mockResolvedValue(true)
    vi.mocked(accountApi.changePassword).mockResolvedValue(undefined)
    const { wrapper } = await open()
    await submit(wrapper)
    expect(vault.openVault).toHaveBeenCalledWith(expect.anything(), 'a-new-long-password')

    vi.mocked(vault.openVault).mockClear()
    vault.openUserId.value = 'u1'
    await submit(wrapper)
    expect(vault.openVault).not.toHaveBeenCalled()
    vault.openUserId.value = null
  })

  it('still says it is done when the store cannot be moved', async () => {
    vi.mocked(isRegistered).mockResolvedValue(true)
    vi.mocked(accountApi.changePassword).mockResolvedValue(undefined)
    vi.mocked(vault.changeVaultPassword).mockRejectedValue(new Error('storage'))
    const { wrapper } = await open()
    await submit(wrapper)
    expect(wrapper.text()).toContain(messages.en.auth.change.done)
  })
})

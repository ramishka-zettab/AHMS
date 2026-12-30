import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as authApi from '../../core/auth/authApi'
import { messages } from '../../core/i18n'
import { request, transaction } from '../../core/offline/db'
import { saveDevice, saveUploadPolicy } from '../../core/offline/device'
import { addEntry, listEntries } from '../../core/offline/outbox'
import { closeVault, openUserId, openVault, openVaultOffline } from '../../core/offline/vault'
import { mountApp, testUser } from '../../test/mountApp'
import { resetOfflineStore, testRecoveryKey } from '../../test/offline'

vi.mock('../../core/auth/authApi')

const text = messages.en.offline.keyPrompt
const prompt = () => document.body.querySelector<HTMLElement>('.store-key-prompt')
const click = async (selector: string) => {
  prompt()!.querySelector<HTMLElement>(selector)!.click()
  await flushPromises()
}
async function enterPrevious(password: string) {
  const input = prompt()!.querySelector('input')!
  input.value = password
  input.dispatchEvent(new Event('input'))
  prompt()!
    .querySelector('form')!
    .dispatchEvent(new Event('submit', { cancelable: true }))
}

const vaultRow = () =>
  transaction(['vaults'], 'readonly', (tx) => request(tx.objectStore('vaults').get('u1')))

/** A store made with "old", then a sign-in with the new password. */
async function changedPassword(waitingEntry: boolean) {
  await openVault(testUser(), 'old')
  if (waitingEntry) await addEntry({ entity: 'patient', type: 'patient.register', payload: {} })
  closeVault()
  const app = await mountApp()
  vi.mocked(authApi.login).mockResolvedValue({
    accessToken: 'a',
    refreshToken: 'r',
    user: testUser(),
  })
  await app.auth.login('test.user', 'new')
  await vi.waitFor(() => expect(prompt()).not.toBeNull())
  return app
}

describe('previous password prompt', () => {
  beforeEach(async () => {
    vi.resetAllMocks()
    sessionStorage.clear()
    document.body.innerHTML = ''
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
  })

  it('refuses a wrong previous password and re-wraps with the right one', async () => {
    await changedPassword(true)
    await enterPrevious('nope')
    await vi.waitFor(() => expect(prompt()!.textContent).toContain(text.wrong))
    await enterPrevious('old')
    await vi.waitFor(() => expect(openUserId.value).toBe('u1'))
    closeVault()
    expect(await openVault(testUser(), 'new')).toBe('open')
  }, 20_000) // slow by design: six password key derivations of 600,000 rounds each

  // AHMS-137: a password changes through an administrator's reset link, also when a disabled user is enabled.
  it('appears after a reset link, at the sign-in from the sign-in page', async () => {
    await openVault(testUser(), 'old')
    closeVault()
    vi.mocked(authApi.passwordReset).mockResolvedValue()
    vi.mocked(authApi.login).mockResolvedValue({
      accessToken: 'a',
      refreshToken: 'r',
      user: testUser(),
    })
    const { wrapper, router } = await mountApp('/reset-password#token=t', null)
    for (const input of wrapper.findAll('input')) await input.setValue('a-new-long-password')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    await wrapper.get('.reset-sign-in').trigger('click')
    await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('login'))
    await vi.waitFor(() => expect(wrapper.find('input[name="username"]').exists()).toBe(true))
    await wrapper.get('input[name="username"]').setValue('test.user')
    await wrapper.get('input[name="password"]').setValue('a-new-long-password')
    await wrapper.get('form').trigger('submit')

    await vi.waitFor(() => expect(prompt()).not.toBeNull(), { timeout: 10_000 })
    await enterPrevious('old')
    await vi.waitFor(() => expect(openUserId.value).toBe('u1'), { timeout: 10_000 })
  }, 20_000)

  // AHMS-156: without this, a re-wrapped or new store could not be opened offline until the next sign-in.
  it.each([
    ['re-wrapped', () => enterPrevious('old')],
    ['new', () => click('.forgot')],
  ])(
    'keeps the profile with a %s store, for signing in offline',
    async (_kind, answer) => {
      await changedPassword(false)
      await answer()
      await vi.waitFor(async () => expect(await vaultRow()).toHaveProperty('profile'), 10_000)
      closeVault()
      const opened = await openVaultOffline({ username: 'test.user' }, 'new')
      expect(opened).toMatchObject({ displayName: 'Test User' })
    },
    20_000,
  )

  it('keeps waiting entries when the previous password is forgotten', async () => {
    await changedPassword(true)
    await click('.forgot')
    await vi.waitFor(() => expect(prompt()!.textContent).toContain(text.kept))
    expect(openUserId.value).toBeNull()
    expect((await listEntries())[0]!.status).toBe('PENDING')
    await click('.not-now')
    closeVault()
    expect(await openVault(testUser(), 'old')).toBe('open')
  })

  it('asks before handing waiting entries over for approval, then makes a new store', async () => {
    const { info } = await testRecoveryKey()
    await saveUploadPolicy({ warnAfterHours: 4, reviewAfterHours: 24, recoveryKey: info })
    await changedPassword(true)

    await click('.forgot')
    await vi.waitFor(() => expect(prompt()!.textContent).toContain(text.handOver))
    expect(openUserId.value).toBeNull()
    expect((await listEntries())[0]).not.toHaveProperty('handOver')
    expect(prompt()!.querySelector('.forgot')!.textContent).toContain(text.sendForApproval)

    await click('.forgot')
    await vi.waitFor(() => expect(openUserId.value).toBe('u1'))
    expect((await listEntries())[0]).toMatchObject({ status: 'PENDING', handOver: true })
  }, 20_000)

  it('makes a new store when it is forgotten and nothing is waiting', async () => {
    await changedPassword(false)
    await click('.forgot')
    await vi.waitFor(() => expect(openUserId.value).toBe('u1'))
    closeVault()
    expect(await openVault(testUser(), 'new')).toBe('open')
  })
})

import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as authApi from '../../core/auth/authApi'
import { messages } from '../../core/i18n'
import { saveDevice } from '../../core/offline/device'
import { closeVault } from '../../core/offline/vault'
import { mountApp, testUser } from '../../test/mountApp'
import { resetOfflineStore } from '../../test/offline'

vi.mock('../../core/auth/authApi')

const user = testUser()
const session = { accessToken: 'a', refreshToken: 'r', user }
const body = (key: 'body' | 'reload') => messages.en.auth.lock[key].replace('{name}', 'Test User')
const overlayText = () => document.body.querySelector('.lock-overlay')?.textContent ?? ''

/** The page as it loads in a tab that already has a session. */
async function reload(path = '/') {
  document.body.innerHTML = ''
  closeVault()
  const app = await mountApp(path, null)
  await flushPromises()
  return app
}

describe('why the screen is locked', () => {
  beforeEach(async () => {
    vi.resetAllMocks()
    sessionStorage.clear()
    document.body.innerHTML = ''
    closeVault()
    await resetOfflineStore()
    sessionStorage.setItem('ahms.refreshToken', 'saved')
    vi.mocked(authApi.refresh).mockResolvedValue(session)
    vi.mocked(authApi.login).mockResolvedValue(session)
    vi.mocked(authApi.lock).mockResolvedValue(undefined)
    vi.mocked(authApi.logout).mockResolvedValue(undefined)
  })
  const register = () =>
    saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')

  it('says the page was reloaded, also after reloading again', async () => {
    await register()
    const first = await reload()
    expect(overlayText()).toContain(body('reload'))
    first.wrapper.unmount()

    vi.mocked(authApi.refresh).mockResolvedValue({ ...session, lock: 'LOCKED' })
    const again = await reload()
    expect(overlayText()).toContain(body('reload'))
    again.wrapper.unmount()
  })

  it('says inactivity at an idle lock, also after an earlier reload', async () => {
    await register()
    const { wrapper, auth } = await reload()
    await auth.unlock('pw')
    auth.lock()
    await flushPromises()
    expect(overlayText()).toContain(body('body'))
    wrapper.unmount()
  })

  it('still says inactivity when an idle lock was reloaded', async () => {
    sessionStorage.setItem('ahms.locked', '1')
    const { wrapper } = await reload()
    expect(overlayText()).toContain(body('body'))
    wrapper.unmount()
  })

  it('keeps the reason when the waiting-room screen locks itself and is then left', async () => {
    await register()
    const { wrapper, router } = await reload('/queue/display')
    await router.push('/')
    await flushPromises()
    expect(overlayText()).toContain(body('reload'))
    wrapper.unmount()
  })
})

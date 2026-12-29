import { mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { loadDevice, saveDevice } from '../../core/offline/device'
import { mountApp, testUser } from '../../test/mountApp'
import { dumpDatabase, resetOfflineStore } from '../../test/offline'
import type { DeviceApi } from './deviceApi'
import DeviceSetupPage from './DeviceSetupPage.vue'

const text = messages.en.offline.device
const CREDENTIAL = 'very-secret-credential'

const register = vi.fn<DeviceApi['register']>()
const persist = vi.fn<() => Promise<boolean>>()

async function mountPage() {
  const wrapper = mount(DeviceSetupPage, {
    props: { api: { register } },
    global: { plugins: [createPinia(), createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  // The page reads what is already set up from disk first.
  await vi.waitFor(() => expect(wrapper.find('form, p').exists()).toBe(true))
  return wrapper
}
type Page = Awaited<ReturnType<typeof mountPage>>

async function submit(page: Page) {
  await page.get('input[name="shortName"]').setValue('rec1')
  await page.get('input[name="department"]').setValue(' Reception ')
  await page.get('form').trigger('submit')
}
const shows = (page: Page, message: string) =>
  vi.waitFor(() => expect(page.text()).toContain(message))

describe('set up this computer', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    register.mockReset().mockResolvedValue({ credential: CREDENTIAL })
    persist.mockReset().mockResolvedValue(true)
    Object.defineProperty(navigator, 'storage', { configurable: true, value: { persist } })
    sessionStorage.clear()
    document.body.innerHTML = ''
    await resetOfflineStore()
    await loadDevice()
  })

  it('registers the computer, stores it and asks for persistent storage', async () => {
    const consoles = (['log', 'info', 'warn', 'error', 'debug'] as const).map((m) =>
      vi.spyOn(console, m),
    )
    const page = await mountPage()
    await submit(page)
    await shows(page, text.signInAgain)

    expect(register).toHaveBeenCalledWith({
      shortName: 'REC1',
      department: 'Reception',
      wardMain: false,
    })
    expect(await loadDevice()).toMatchObject({ shortName: 'REC1', department: 'Reception' })
    expect(persist).toHaveBeenCalled()
    expect(page.text()).not.toContain(text.persistRefused)
    expect(page.find('form').exists()).toBe(false)
    expect(document.body.innerHTML).not.toContain(CREDENTIAL)
    expect(await dumpDatabase()).not.toContain(CREDENTIAL)
    expect(JSON.stringify(consoles.flatMap((spy) => spy.mock.calls))).not.toContain(CREDENTIAL)
  })

  it('warns when the browser refuses persistent storage', async () => {
    persist.mockResolvedValue(false)
    const page = await mountPage()
    await submit(page)
    await shows(page, text.persistRefused)
  })

  it.each([
    [409, text.nameTaken],
    [404, text.apiOff],
    [0, messages.en.error.network],
  ])('says why when the server answers %s', async (status, message) => {
    register.mockRejectedValue(
      new ApiRequestError(status, {
        ...UNKNOWN_ERROR,
        messageKey: status ? 'error.unknown' : 'error.network',
      }),
    )
    const page = await mountPage()
    await submit(page)
    await shows(page, message)
    expect(await loadDevice()).toBeNull()
  })

  it('is blocked while offline, like the other screens that need the server', async () => {
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const { wrapper } = await mountApp(
      '/admin/this-computer',
      testUser({ permissions: ['settings.edit'] }),
    )
    expect(wrapper.find('[data-test="needs-connection"]').exists()).toBe(true)
    expect(wrapper.find('input[name="shortName"]').exists()).toBe(false)
  })

  it('does not use up a name when this browser cannot store anything', async () => {
    const page = await mountPage()
    Reflect.deleteProperty(globalThis, 'indexedDB')
    const { closeDb } = await import('../../core/offline/db')
    await closeDb()
    await submit(page)
    await shows(page, text.storageFailed)
    expect(register).not.toHaveBeenCalled()
  })

  // Plain HTTP on a LAN address: the browser has a database there, but no encryption and no Web Locks.
  it.each([
    ['encryption', () => vi.spyOn(crypto, 'subtle', 'get').mockReturnValue(undefined as never)],
    [
      'Web Locks',
      () => Object.defineProperty(navigator, 'locks', { configurable: true, value: undefined }),
    ],
  ])('does not use up a name on an origin without %s', async (_name, remove) => {
    const page = await mountPage()
    remove()
    await submit(page)
    await shows(page, text.storageFailed)
    expect(register).not.toHaveBeenCalled()
  })

  it('shows what is set up instead of the form', async () => {
    await saveDevice({ shortName: 'PH1', department: 'Pharmacy', wardMain: true }, CREDENTIAL)
    const page = await mountPage()
    await shows(page, 'PH1, Pharmacy')
    expect(page.find('form').exists()).toBe(false)
  })

  it('needs settings.edit', async () => {
    const { router } = await mountApp('/admin/this-computer', testUser())
    expect(router.currentRoute.value.name).toBe('no-access')
    await router.push('/')
    document.body.innerHTML = ''
    const allowed = await mountApp(
      '/admin/this-computer',
      testUser({ permissions: ['settings.edit'] }),
    )
    expect(allowed.router.currentRoute.value.name).toBe('this-computer')
  })
})

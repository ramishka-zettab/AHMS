import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as authApi from '../../core/auth/authApi'
import { LOCALE_STORAGE_KEY, messages } from '../../core/i18n'
import { mountApp, testUser } from '../../test/mountApp'

vi.mock('../../core/auth/authApi')

describe('app shell', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    localStorage.clear()
    sessionStorage.clear()
    document.body.innerHTML = ''
    document.documentElement.lang = 'en'
  })

  it('hands the header search to the patient list without putting it in the address', async () => {
    const { wrapper, router } = await mountApp('/', testUser({ permissions: ['patient.view'] }))
    const input = wrapper.get('.global-search input')
    await input.setValue('Ann')
    await input.trigger('keyup.enter')
    await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('patients'), {
      timeout: 4000,
    })
    expect(router.currentRoute.value.fullPath).toBe('/patients')
    expect((wrapper.get('[data-test="patient-q"] input').element as HTMLInputElement).value).toBe(
      'Ann',
    )
  })

  it('shows the brand, the side menu, the search box and the online pill in English', async () => {
    const { wrapper } = await mountApp()
    expect(wrapper.text()).toContain(messages.en.app.name)
    expect(wrapper.text()).toContain(messages.en.menu.home)
    expect(wrapper.find('.connection-pill').exists()).toBe(true)
    const search = wrapper.get('.global-search input')
    expect(search.attributes('placeholder')).toBe(messages.en.shell.search)
  })

  it.each(['si', 'ta'] as const)(
    'switches to %s: text, page language and saved choice',
    async (code) => {
      const { wrapper } = await mountApp()
      await wrapper.get(`[data-locale="${code}"]`).trigger('click')
      await flushPromises()
      expect(wrapper.text()).toContain(messages[code].app.name)
      expect(wrapper.text()).toContain(messages[code].menu.home)
      expect(wrapper.text()).not.toContain(messages.en.menu.home)
      expect(document.documentElement.lang).toBe(code)
      expect(localStorage.getItem(LOCALE_STORAGE_KEY)).toBe(code)
    },
  )

  it('shows the 404 page for an unknown address', async () => {
    const { wrapper } = await mountApp('/does-not-exist')
    expect(wrapper.text()).toContain(messages.en.notFound.title)
  })

  it('shows the signed-in name and welcomes the user', async () => {
    const { wrapper } = await mountApp('/', testUser({ displayName: 'Dr Perera' }))
    expect(wrapper.get('.user-menu').text()).toBe('Dr Perera')
    expect(wrapper.text()).toContain('Welcome, Dr Perera')
  })

  it('sends someone who is not signed in to the sign-in page, with no menu', async () => {
    const { wrapper, router } = await mountApp('/patients', null)
    expect(router.currentRoute.value.name).toBe('login')
    expect(router.currentRoute.value.query.redirect).toBe('/patients')
    expect(wrapper.find('.login-page').exists()).toBe(true)
    expect(wrapper.find('.v-navigation-drawer').exists()).toBe(false)
  })

  it('goes back to the sign-in page when the session ends', async () => {
    vi.mocked(authApi.logout).mockResolvedValue(undefined)
    const { auth, router } = await mountApp()
    await auth.logout()
    await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('login'))
    expect(authApi.logout).toHaveBeenCalledWith('test-refresh')
  })
})

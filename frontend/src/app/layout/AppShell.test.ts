import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as authApi from '../../core/auth/authApi'
import { LOCALE_STORAGE_KEY, messages } from '../../core/i18n'
import { mountApp, testUser } from '../../test/mountApp'

vi.mock('../../core/auth/authApi')

describe('app shell', () => {
  beforeEach(() => {
    window.innerWidth = 1280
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
    expect(search.attributes('placeholder')).toBe(messages.en.shell.searchHint)
  })

  it('keeps the side menu open, with no menu button, on a wide screen', async () => {
    const { wrapper } = await mountApp()
    expect(wrapper.get('.v-navigation-drawer').classes()).toContain('v-navigation-drawer--active')
    expect(wrapper.get('.v-navigation-drawer').classes()).not.toContain(
      'v-navigation-drawer--temporary',
    )
    expect(wrapper.find('[data-test="menu-toggle"]').exists()).toBe(false)
  })

  it('hides the side menu at phone width until the menu button is used', async () => {
    window.innerWidth = 390
    const { wrapper } = await mountApp()
    const drawer = () => wrapper.get('.v-navigation-drawer').classes()
    const button = wrapper.get('[data-test="menu-toggle"]')
    expect(drawer()).toContain('v-navigation-drawer--temporary')
    expect(drawer()).not.toContain('v-navigation-drawer--active')
    expect(button.attributes('aria-label')).toBe(messages.en.shell.menu)
    expect(button.attributes('aria-expanded')).toBe('false')

    await button.trigger('click')
    await flushPromises()
    expect(drawer()).toContain('v-navigation-drawer--active')
    expect(button.attributes('aria-expanded')).toBe('true')
  })

  it('closes the phone menu after a screen is chosen', async () => {
    window.innerWidth = 390
    const { wrapper, router } = await mountApp('/', testUser({ permissions: ['patient.view'] }))
    await wrapper.get('[data-test="menu-toggle"]').trigger('click')
    await flushPromises()
    await wrapper.get('.v-navigation-drawer a[href="/patients"]').trigger('click')
    await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('patients'), {
      timeout: 4000,
    })
    await flushPromises()
    expect(wrapper.get('.v-navigation-drawer').classes()).not.toContain(
      'v-navigation-drawer--active',
    )
  })

  // The top bar has no room for the three language buttons on a phone: the last ones would be off screen.
  it.each([
    [390, '.v-navigation-drawer', '.v-app-bar'],
    [768, '.v-app-bar', '.v-navigation-drawer'],
  ])('at %i px puts the language buttons in %s', async (width, inside, outside) => {
    window.innerWidth = width
    const { wrapper } = await mountApp()
    for (const code of ['en', 'si', 'ta']) {
      expect(wrapper.find(`${inside} [data-locale="${code}"]`).exists()).toBe(true)
      expect(wrapper.find(`${outside} [data-locale="${code}"]`).exists()).toBe(false)
    }
  })

  // On a narrow top bar the app name and a long user name leave the patient search no room.
  it.each([390, 768])('at %i px gives the top bar to the search box', async (width) => {
    window.innerWidth = width
    const { wrapper } = await mountApp('/', testUser({ displayName: 'Dr Perera' }))
    expect(wrapper.find('.v-app-bar-title').exists()).toBe(false)
    expect(wrapper.get('.user-menu .text-truncate').text()).toBe('Dr Perera')
    await wrapper.get('.user-menu').trigger('click')
    await flushPromises()
    expect(document.querySelector('.v-overlay--active')?.textContent).toContain('Dr Perera')
  })

  it('shows the app name and the whole user name on a wide screen', async () => {
    const { wrapper } = await mountApp('/', testUser({ displayName: 'Dr Perera' }))
    expect(wrapper.get('.v-app-bar-title').text()).toBe(messages.en.app.name)
    expect(wrapper.find('.user-menu .text-truncate').exists()).toBe(false)
  })

  // The full sentence fits no search box in the top bar; the accessible name keeps it.
  it.each([
    [390, messages.en.shell.searchShort],
    [1279, messages.en.shell.searchShort],
    [1280, messages.en.shell.searchHint],
  ])('at %i px shows the search hint "%s"', async (width, hint) => {
    window.innerWidth = width
    const { wrapper } = await mountApp()
    const input = wrapper.get('.global-search input')
    expect(input.attributes('placeholder')).toBe(hint)
    expect(input.attributes('aria-label')).toBe(messages.en.shell.search)
  })

  // Beside the menu button, the connection state and the user, a phone has no room left for the search.
  it.each([
    [390, true],
    [768, false],
  ])('at %i px has the search box on its own row: %s', async (width, ownRow) => {
    window.innerWidth = width
    const { wrapper } = await mountApp()
    expect(wrapper.findAll('.global-search')).toHaveLength(1)
    expect(wrapper.find('.v-toolbar__extension .global-search').exists()).toBe(ownRow)
  })

  // Two redraws of the whole shell: about a second alone, over the default limit on a loaded machine.
  it('follows the window as it crosses the phone breakpoint', async () => {
    const { wrapper } = await mountApp()
    const drawer = () => wrapper.get('.v-navigation-drawer').classes()
    const resize = async (width: number) => {
      window.innerWidth = width
      window.dispatchEvent(new Event('resize'))
      await flushPromises()
    }
    await resize(390)
    expect(drawer()).not.toContain('v-navigation-drawer--active')
    await resize(1280)
    expect(drawer()).toContain('v-navigation-drawer--active')
  }, 20_000)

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

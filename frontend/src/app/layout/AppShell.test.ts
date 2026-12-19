import { mount, flushPromises } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { beforeEach, describe, expect, it } from 'vitest'
import { createMemoryHistory } from 'vue-router'
import { LOCALE_STORAGE_KEY, createAppI18n, messages } from '../../core/i18n'
import App from '../App.vue'
import { createAppRouter } from '../router'
import { createAppVuetify } from '../vuetify'

async function mountApp(path = '/') {
  const router = createAppRouter(createMemoryHistory())
  router.push(path)
  await router.isReady()
  const wrapper = mount(App, {
    global: {
      plugins: [createPinia(), createAppVuetify(), createAppI18n('en'), router],
    },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

describe('app shell', () => {
  beforeEach(() => {
    localStorage.clear()
    document.body.innerHTML = ''
    document.documentElement.lang = 'en'
  })

  it('shows the brand, the side menu and the online pill in English', async () => {
    const wrapper = await mountApp()
    expect(wrapper.text()).toContain(messages.en.app.name)
    expect(wrapper.text()).toContain(messages.en.menu.home)
    expect(wrapper.find('.connection-pill').exists()).toBe(true)
  })

  it.each(['si', 'ta'] as const)(
    'switches to %s: text, page language and saved choice',
    async (code) => {
      const wrapper = await mountApp()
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
    const wrapper = await mountApp('/does-not-exist')
    expect(wrapper.text()).toContain(messages.en.notFound.title)
  })
})

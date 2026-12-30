import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, onMounted } from 'vue'
import { createAppI18n, messages } from '../../core/i18n'
import { mountApp, testUser } from '../../test/mountApp'
import { createAppVuetify } from '../vuetify'
import NeedsConnection from './NeedsConnection.vue'
import SettingsPage from '../../modules/settings/SettingsPage.vue'

vi.mock('../../core/auth/authApi')

const BLOCK = '[data-test="needs-connection"]'

function setOnline(value: boolean) {
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(value)
  window.dispatchEvent(new Event(value ? 'online' : 'offline'))
  return flushPromises()
}

const mounted = vi.fn<() => void>()
const Screen = defineComponent({
  setup: () => onMounted(mounted),
  template: '<input data-test="field" />',
})
const mountBlock = () =>
  mount(NeedsConnection, {
    slots: { default: Screen },
    global: { plugins: [createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })

describe('needs connection block', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    localStorage.clear()
    sessionStorage.clear()
    document.body.innerHTML = ''
  })
  afterEach(() => vi.restoreAllMocks())

  it('shows the screen and no block while online', () => {
    const wrapper = mountBlock()
    expect(wrapper.find(BLOCK).exists()).toBe(false)
    expect(wrapper.get('[data-test="field"]').isVisible()).toBe(true)
  })

  it('does not open the screen when offline, and opens it when the connection is back', async () => {
    await setOnline(false)
    const wrapper = mountBlock()
    expect(wrapper.get(BLOCK).text()).toContain(messages.en.shell.needsConnection)
    expect(mounted).not.toHaveBeenCalled()

    await setOnline(true)
    expect(wrapper.find(BLOCK).exists()).toBe(false)
    expect(mounted).toHaveBeenCalledOnce()
  })

  it('hides an open screen when the connection drops and keeps what was typed', async () => {
    const wrapper = mountBlock()
    await wrapper.get('[data-test="field"]').setValue('half typed')

    await setOnline(false)
    expect(wrapper.find(BLOCK).exists()).toBe(true)
    expect(wrapper.get('[data-test="field"]').isVisible()).toBe(false)

    await setOnline(true)
    const field = wrapper.get('[data-test="field"]')
    expect(field.isVisible()).toBe(true)
    expect((field.element as HTMLInputElement).value).toBe('half typed')
  })

  it.each([
    ['/admin/settings', 'settings.edit'],
    ['/clinical-settings', 'settings.clinical.approve'],
    ['/admin/reference-data', 'settings.edit'],
    ['/admin/number-sequences', 'settings.edit'],
    ['/admin/roles', 'role.manage'],
    ['/admin/users', 'user.manage'],
    ['/sync/clashes', 'conflict.resolve'],
    ['/my-queue', 'queue.serve'],
    ['/patients/7/history', 'consultation.view'],
  ])('blocks %s offline', async (path, permission) => {
    await setOnline(false)
    const { wrapper } = await mountApp(path, testUser({ permissions: [permission] }))
    expect(wrapper.find(BLOCK).exists()).toBe(true)
  })

  it.each([
    ['/', ''],
    ['/patients/register', 'patient.create'],
    ['/queue', 'appointment.manage'],
  ])('leaves %s usable offline', async (path, permission) => {
    await setOnline(false)
    const { wrapper } = await mountApp(path, testUser({ permissions: [permission] }))
    expect(wrapper.find(BLOCK).exists()).toBe(false)
  })

  it('does not carry the block over to the next screen', async () => {
    await setOnline(false)
    const { wrapper, router } = await mountApp(
      '/admin/roles',
      testUser({ permissions: ['role.manage'] }),
    )
    await router.push('/')
    await flushPromises()
    expect(wrapper.find(BLOCK).exists()).toBe(false)
  })

  it('does not open a second blocked screen offline after one was open online', async () => {
    const { wrapper, router } = await mountApp(
      '/admin/roles',
      testUser({ permissions: ['role.manage', 'settings.edit'] }),
    )
    await setOnline(false)
    await router.push('/admin/settings')
    await flushPromises()
    expect(wrapper.find(BLOCK).exists()).toBe(true)
    expect(wrapper.findComponent(SettingsPage).exists()).toBe(false)
  })
})

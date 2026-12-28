import { DOMWrapper, flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { createAppI18n, messages } from '../../core/i18n'
import type { SettingsApi } from './api'
import ClinicalSettingsPage from './ClinicalSettingsPage.vue'
import { apiError, fakeSettingsApi, setting } from './testData'
import type { ClinicalSettingView } from './types'

const clinical = (
  overrides: Partial<ClinicalSettingView> & { key: string },
): ClinicalSettingView => ({
  ...setting({ group: 'WARD', requiresClinicalApproval: true, ...overrides }),
  pendingByMe: overrides.pendingByMe ?? false,
})
const rounds = clinical({
  key: 'ward.round_times',
  type: 'TIME_LIST',
  value: '07:00',
  pendingValue: '08:00,20:00',
  lockVersion: 5,
  labels: { en: 'Round times', si: null, ta: null },
})
const mine = clinical({
  key: 'ward.vitals_interval',
  type: 'INTEGER',
  unit: 'HOURS',
  pendingValue: '6',
  pendingByMe: true,
})
const idle = clinical({ key: 'ward.meal_times', type: 'TIME_LIST' })

const loaded = (rows: ClinicalSettingView[] = [rounds, mine, idle]) =>
  fakeSettingsApi({ listClinical: vi.fn().mockResolvedValue(rows) })

async function mountPage(api: SettingsApi) {
  const wrapper = mount(ClinicalSettingsPage, {
    props: { api },
    global: { plugins: [createPinia(), createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}
type Page = Awaited<ReturnType<typeof mountPage>>
const row = (w: Page, key: string) => w.get(`[data-test="setting-${key}"]`)
const button = (w: Page, key: string, which: 'approve' | 'reject') =>
  row(w, key).get(`[data-test="${which}"]`)
const dialog = (testId: string) => new DOMWrapper(document.body).find(`[data-test="${testId}"]`)
async function decide(w: Page, key: string, which: 'approve' | 'reject') {
  await button(w, key, which).trigger('click')
  await flushPromises()
}
async function confirm() {
  await dialog('confirm-decision').trigger('click')
  await flushPromises()
}

afterEach(() => {
  vi.restoreAllMocks()
  document.body.innerHTML = ''
})

describe('clinical settings approval screen', () => {
  it('lists the value in force and the value waiting', async () => {
    const wrapper = await mountPage(loaded())
    expect(row(wrapper, 'ward.round_times').get('[data-test="in-force"]').text()).toContain('07:00')
    expect(row(wrapper, 'ward.round_times').get('[data-test="waiting"]').text()).toContain(
      '08:00, 20:00',
    )
    expect(row(wrapper, 'ward.meal_times').get('[data-test="in-force"]').text()).toContain(
      messages.en.settings.notSet,
    )
    expect(row(wrapper, 'ward.meal_times').find('[data-test="approve"]').exists()).toBe(false)
  })

  it('approves only after confirmation, with the lock version shown', async () => {
    const api = loaded()
    const wrapper = await mountPage(api)
    await decide(wrapper, 'ward.round_times', 'approve')
    expect(api.approve).not.toHaveBeenCalled()
    expect(dialog('confirm-dialog').text()).toContain('07:00 → 08:00, 20:00')
    await confirm()
    expect(api.approve).toHaveBeenCalledExactlyOnceWith('ward.round_times', 5)
    expect(api.listClinical).toHaveBeenCalledTimes(2)
  })

  it('rejects only after confirmation', async () => {
    const api = loaded()
    const wrapper = await mountPage(api)
    await decide(wrapper, 'ward.round_times', 'reject')
    expect(api.reject).not.toHaveBeenCalled()
    await confirm()
    expect(api.reject).toHaveBeenCalledExactlyOnceWith('ward.round_times', 5)
    expect(api.approve).not.toHaveBeenCalled()
  })

  it('disables both buttons for the person who proposed the value, and says why', async () => {
    const wrapper = await mountPage(loaded())
    expect(button(wrapper, 'ward.vitals_interval', 'approve').attributes('disabled')).toBeDefined()
    expect(button(wrapper, 'ward.vitals_interval', 'reject').attributes('disabled')).toBeUndefined()
    expect(row(wrapper, 'ward.vitals_interval').text()).toContain(messages.en.settings.secondPerson)
    expect(row(wrapper, 'ward.round_times').text()).not.toContain(messages.en.settings.secondPerson)
  })

  it('reloads with a message on a conflict', async () => {
    const api = loaded()
    api.approve.mockRejectedValue(apiError(409))
    const wrapper = await mountPage(api)
    await decide(wrapper, 'ward.round_times', 'approve')
    await confirm()
    expect(wrapper.get('[data-test="error"]').text()).toBe(messages.en.settings.reloaded)
    expect(api.listClinical).toHaveBeenCalledTimes(2)
  })

  it('shows the server refusal', async () => {
    const api = loaded()
    api.approve.mockRejectedValue(apiError(403))
    const wrapper = await mountPage(api)
    await decide(wrapper, 'ward.round_times', 'approve')
    await confirm()
    expect(wrapper.get('[data-test="error"]').text()).toBe(messages.en.error.http['403'])
  })

  it('disables both buttons and shows a banner while offline', async () => {
    const wrapper = await mountPage(loaded())
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    window.dispatchEvent(new Event('offline'))
    await flushPromises()
    expect(wrapper.get('[data-test="offline"]').text()).toBe(messages.en.settings.offline)
    expect(button(wrapper, 'ward.round_times', 'approve').attributes('disabled')).toBeDefined()
    expect(button(wrapper, 'ward.round_times', 'reject').attributes('disabled')).toBeDefined()
  })
})

import { DOMWrapper, flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory } from 'vue-router'
import { createAppRouter } from '../../app/router'
import { createAppVuetify } from '../../app/vuetify'
import seedSql from '../../../../backend/src/main/resources/db/migration/R__core_setting.sql?raw'
import { createAppI18n, messages, type LocaleCode } from '../../core/i18n'
import type { SettingsApi } from './api'
import SettingsPage from './SettingsPage.vue'
import { apiError, fakeSettingsApi, setting } from './testData'
import type { SettingView } from './types'

const name = setting({
  key: 'hospital.name',
  group: 'HOSPITAL',
  labels: { en: 'Hospital name', si: 'රෝහලේ නම', ta: null },
  min: '1',
  max: '200',
})
const logo = setting({
  key: 'hospital.logo',
  group: 'HOSPITAL',
  type: 'DOCUMENT',
  labels: { en: 'Logo', si: null, ta: null },
})
const currency = setting({ key: 'money.currency', value: 'XTS', lockVersion: 1 })
const tax = setting({
  key: 'money.tax_rate',
  type: 'DECIMAL',
  unit: 'PERCENT',
  value: '5',
  min: '0',
  max: '100',
  lockVersion: 3,
  labels: { en: 'Tax rate', si: null, ta: null },
})
const rounding = setting({
  key: 'money.rounding',
  type: 'DECIMAL',
  unit: 'MONEY',
  value: '2',
  lockVersion: 1,
})
const mfa = setting({
  key: 'security.mfa',
  group: 'SECURITY',
  type: 'CHOICE',
  choices: ['ALL', 'OPTIONAL'],
  labels: { en: 'Two-step sign-in', si: null, ta: null },
})
const rounds = setting({
  key: 'ward.round_times',
  group: 'WARD',
  type: 'TIME_LIST',
  requiresClinicalApproval: true,
  value: '07:00',
  pendingValue: '08:00,20:00',
  lockVersion: 5,
  labels: { en: 'Round times', si: null, ta: null },
})
const all = [name, logo, currency, tax, rounding, mfa, rounds]

const loaded = (rows: SettingView[] = all) =>
  fakeSettingsApi({ list: vi.fn().mockResolvedValue(rows) })

async function mountPage(api: SettingsApi, locale: LocaleCode = 'en') {
  const router = createAppRouter(createMemoryHistory())
  const wrapper = mount(SettingsPage, {
    props: { api },
    global: { plugins: [createPinia(), createAppVuetify(), createAppI18n(locale), router] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}
type Page = Awaited<ReturnType<typeof mountPage>>

const row = (w: Page, key: string) => w.get(`[data-test="setting-${key}"]`)
const input = (w: Page, key: string) => row(w, key).get('input')
const inputValue = (w: Page, key: string) => (input(w, key).element as HTMLInputElement).value
const type = async (w: Page, key: string, value: string) => {
  await input(w, key).setValue(value)
  await flushPromises()
}
/** Dialogs are teleported to the body. */
const dialog = (testId: string) => new DOMWrapper(document.body).find(`[data-test="${testId}"]`)
const openConfirm = async (w: Page) => {
  await w.get('[data-test="save"]').trigger('click')
  await flushPromises()
}
const confirm = async () => {
  await dialog('confirm-save').trigger('click')
  await flushPromises()
}

afterEach(() => {
  vi.restoreAllMocks()
  document.body.innerHTML = ''
})

describe('settings screen', () => {
  it('shows one card per group that has settings', async () => {
    const wrapper = await mountPage(loaded())
    const cards = wrapper.findAll('[data-test^="group-"]').map((c) => c.attributes('data-test'))
    expect(cards).toEqual(['group-HOSPITAL', 'group-MONEY', 'group-SECURITY', 'group-WARD'])
    expect(wrapper.get('[data-test="group-HOSPITAL"]').text()).toContain('Hospital name')
  })

  it('labels in the current language, falling back to English', async () => {
    const wrapper = await mountPage(loaded(), 'si')
    expect(row(wrapper, 'hospital.name').text()).toContain('රෝහලේ නම')
    expect(row(wrapper, 'money.tax_rate').text()).toContain('Tax rate')
  })

  it('gives each type its input and keeps the document read-only', async () => {
    const wrapper = await mountPage(loaded())
    expect(input(wrapper, 'money.tax_rate').attributes('type')).toBe('number')
    expect(input(wrapper, 'hospital.name').attributes('type')).toBe('text')
    expect(row(wrapper, 'security.mfa').find('.v-select').exists()).toBe(true)
    expect(row(wrapper, 'hospital.logo').find('input').exists()).toBe(false)
    expect(row(wrapper, 'hospital.logo').text()).toContain(messages.en.settings.documentLater)
  })

  it('shows the unit, the allowed range and "Not set"', async () => {
    const wrapper = await mountPage(loaded())
    expect(row(wrapper, 'money.tax_rate').text()).toContain('%')
    expect(row(wrapper, 'money.tax_rate').text()).toContain('Allowed: 0 to 100')
    expect(row(wrapper, 'money.rounding').text()).toContain('XTS')
    expect(row(wrapper, 'hospital.name').text()).toContain('Length: 1 to 200 characters')
    expect(row(wrapper, 'hospital.name').text()).toContain(messages.en.settings.notSet)
  })

  it('links the money card to the reference data screen', async () => {
    const wrapper = await mountPage(loaded())
    const link = wrapper.get('[data-test="group-MONEY"] [data-test="payment-methods"]')
    expect(link.attributes('href')).toBe('/admin/reference-data')
  })

  it('shows the value in force and the value waiting of a clinical setting', async () => {
    const wrapper = await mountPage(loaded())
    expect(row(wrapper, 'ward.round_times').get('[data-test="in-force"]').text()).toContain('07:00')
    expect(row(wrapper, 'ward.round_times').get('[data-test="waiting"]').text()).toContain(
      '08:00, 20:00',
    )
    expect(inputValue(wrapper, 'ward.round_times')).toBe('08:00,20:00')
  })

  it('offers Save and Discard only once something changed, and marks the field', async () => {
    const wrapper = await mountPage(loaded())
    expect(wrapper.find('[data-test="save"]').exists()).toBe(false)
    await type(wrapper, 'money.tax_rate', '8')
    expect(row(wrapper, 'money.tax_rate').find('[data-test="changed"]').exists()).toBe(true)
    expect(row(wrapper, 'money.rounding').find('[data-test="changed"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="save"]').text()).toBe('Save 1 change')
    await type(wrapper, 'money.rounding', '5')
    expect(wrapper.get('[data-test="save"]').text()).toBe('Save 2 changes')
    await wrapper.get('[data-test="discard"]').trigger('click')
    expect(inputValue(wrapper, 'money.tax_rate')).toBe('5')
    expect(wrapper.find('[data-test="save"]').exists()).toBe(false)
  })

  it('does not count a value typed back as a change', async () => {
    const wrapper = await mountPage(loaded())
    await type(wrapper, 'money.tax_rate', '8')
    await type(wrapper, 'money.tax_rate', '5')
    expect(wrapper.find('[data-test="save"]').exists()).toBe(false)
  })

  it('refuses to empty a setting that has a value', async () => {
    const wrapper = await mountPage(loaded())
    await type(wrapper, 'money.tax_rate', '')
    expect(row(wrapper, 'money.tax_rate').text()).toContain(messages.en.validation.NotBlank)
    expect(wrapper.get('[data-test="save"]').attributes('disabled')).toBeDefined()
  })

  it('confirms with before and after, then sends only the changed settings', async () => {
    const api = loaded()
    api.save.mockResolvedValue(all.map((s) => (s.key === tax.key ? { ...s, value: '8' } : s)))
    const wrapper = await mountPage(api)
    await type(wrapper, 'money.tax_rate', '8')
    await openConfirm(wrapper)
    expect(api.save).not.toHaveBeenCalled()
    const text = dialog('confirm-dialog').text()
    expect(text).toContain('Tax rate')
    expect(text).toContain('5 → 8')
    expect(dialog('needs-doctor').exists()).toBe(false)
    await confirm()
    expect(api.save).toHaveBeenCalledExactlyOnceWith([
      { key: 'money.tax_rate', value: '8', lockVersion: 3 },
    ])
    expect(inputValue(wrapper, 'money.tax_rate')).toBe('8')
    expect(wrapper.find('[data-test="save"]').exists()).toBe(false)
  })

  it('says when a change waits for a doctor', async () => {
    const wrapper = await mountPage(loaded())
    await type(wrapper, 'ward.round_times', '09:00')
    await openConfirm(wrapper)
    expect(dialog('confirm-dialog').text()).toContain('07:00 → 09:00')
    expect(dialog('needs-doctor').text()).toBe(messages.en.settings.needsDoctor)
  })

  it('shows a server field error at its input until the value changes', async () => {
    const api = loaded()
    api.save.mockRejectedValue(
      apiError(400, [{ field: 'money.tax_rate', messageKey: 'validation.Range' }]),
    )
    const wrapper = await mountPage(api)
    await type(wrapper, 'money.tax_rate', '800')
    await openConfirm(wrapper)
    await confirm()
    expect(row(wrapper, 'money.tax_rate').text()).toContain(messages.en.validation.Range)
    expect(inputValue(wrapper, 'money.tax_rate')).toBe('800')
    await type(wrapper, 'money.tax_rate', '80')
    expect(row(wrapper, 'money.tax_rate').text()).not.toContain(messages.en.validation.Range)
  })

  it('keeps the typed values on a conflict and reloads only when asked', async () => {
    const api = loaded()
    api.save.mockRejectedValue(apiError(409))
    const wrapper = await mountPage(api)
    await type(wrapper, 'money.tax_rate', '8')
    await openConfirm(wrapper)
    await confirm()
    expect(wrapper.get('[data-test="error"]').text()).toContain(messages.en.error.http['409'])
    expect(inputValue(wrapper, 'money.tax_rate')).toBe('8')
    expect(api.list).toHaveBeenCalledTimes(1)

    api.list.mockResolvedValue(
      all.map((s) => {
        if (s.key === tax.key) return { ...s, value: '6', lockVersion: 4 }
        if (s.key === rounding.key) return { ...s, value: '10', lockVersion: 2 }
        return s
      }),
    )
    await wrapper.get('[data-test="reload"]').trigger('click')
    await flushPromises()
    expect(inputValue(wrapper, 'money.tax_rate')).toBe('8')
    expect(inputValue(wrapper, 'money.rounding')).toBe('10')
    expect(row(wrapper, 'money.tax_rate').text()).toContain('6')
    await openConfirm(wrapper)
    expect(dialog('confirm-dialog').text()).toContain('6 → 8')
  })

  it('shows the history of a setting, newest first as sent', async () => {
    const api = loaded()
    api.history.mockResolvedValue([
      {
        action: 'CHANGED',
        oldValue: '4',
        newValue: '5',
        changedBy: 12,
        changedAt: '2026-12-01T04:00:00Z',
      },
    ])
    const wrapper = await mountPage(api)
    await row(wrapper, 'money.tax_rate').get('[data-test="history"]').trigger('click')
    await flushPromises()
    expect(api.history).toHaveBeenCalledExactlyOnceWith('money.tax_rate')
    const text = dialog('history-dialog').text()
    expect(text).toContain(messages.en.settings.action.CHANGED)
    expect(text).toContain('4 → 5')
    expect(text).toContain('12')
  })

  it('translates choice options', async () => {
    const api = loaded([{ ...mfa, value: 'ALL' }])
    const wrapper = await mountPage(api)
    expect(row(wrapper, 'security.mfa').text()).toContain(messages.en.settings.choice.ALL)
  })

  it('shows a banner and blocks saving while offline', async () => {
    const api = loaded()
    const wrapper = await mountPage(api)
    await type(wrapper, 'money.tax_rate', '8')
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    window.dispatchEvent(new Event('offline'))
    await flushPromises()
    expect(wrapper.get('[data-test="offline"]').text()).toBe(messages.en.settings.offline)
    expect(wrapper.get('[data-test="save"]').attributes('disabled')).toBeDefined()
  })

  it('shows a translated message when the settings cannot be loaded', async () => {
    const api = fakeSettingsApi({ list: vi.fn().mockRejectedValue(apiError(403)) })
    const wrapper = await mountPage(api)
    expect(wrapper.get('[data-test="error"]').text()).toContain(messages.en.error.http['403'])
  })

  it('never logs a setting value', async () => {
    const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((level) =>
      vi.spyOn(console, level),
    )
    const api = loaded()
    api.save.mockRejectedValue(apiError(409))
    const wrapper = await mountPage(api)
    await type(wrapper, 'money.tax_rate', '8')
    await openConfirm(wrapper)
    await confirm()
    for (const spy of spies) expect(spy).not.toHaveBeenCalled()
  })
})

/** The duplicate check rows as the database seeds them, so the labels on screen are the real ones. */
const duplicateRules = [
  ...seedSql.matchAll(
    /\('(limits\.duplicate_[a-z_]+)',[\s\S]*?NULL,\r?\n\s*'([^']+)', '([^']+)', '([^']+)',/g,
  ),
].map(([, key, en, si, ta]) =>
  setting({
    key: key!,
    group: 'LIMITS',
    type: 'INTEGER',
    value: '1',
    labels: { en: en!, si: si!, ta: ta! },
  }),
)

describe('duplicate check settings', () => {
  it.each(['en', 'si', 'ta'] as const)(
    'shows every weight and the threshold in %s',
    async (locale) => {
      expect(duplicateRules.map((s) => s.key)).toEqual(
        [
          'same_name',
          'similar_name',
          'same_dob',
          'same_phone',
          'same_nic',
          'flag_threshold',
          'name_max_edits',
        ].map((name) => `limits.duplicate_${name}`),
      )
      const wrapper = await mountPage(loaded(duplicateRules), locale)
      for (const s of duplicateRules) {
        expect(row(wrapper, s.key).text()).toContain(s.labels[locale])
        expect(input(wrapper, s.key).attributes('type')).toBe('number')
      }
    },
  )

  it.each(['en', 'si', 'ta'] as const)(
    'says in %s why an unreachable threshold was refused',
    async (locale) => {
      const api = loaded(duplicateRules)
      const field = 'limits.duplicate_flag_threshold'
      api.save.mockRejectedValue(
        apiError(400, [{ field, messageKey: 'validation.DuplicateThreshold' }]),
      )
      const wrapper = await mountPage(api, locale)
      await type(wrapper, field, '999')
      await openConfirm(wrapper)
      await confirm()
      const message = (messages[locale].validation as Record<string, string>).DuplicateThreshold
      expect(message).toBeTruthy()
      expect(row(wrapper, field).text()).toContain(message)
    },
  )

  it('saves a changed weight', async () => {
    const api = loaded(duplicateRules)
    const wrapper = await mountPage(api)
    await type(wrapper, 'limits.duplicate_same_dob', '45')
    await openConfirm(wrapper)
    await confirm()
    expect(api.save).toHaveBeenCalledExactlyOnceWith([
      { key: 'limits.duplicate_same_dob', value: '45', lockVersion: 0 },
    ])
  })
})

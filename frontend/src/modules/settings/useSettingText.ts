import { useI18n } from 'vue-i18n'
import type { LocaleCode } from '../../core/i18n'
import { labelFor } from '../reference-data/labels'
import type { SettingView } from './types'

/** How setting names and values read on screen, in the current language. */
export function useSettingText() {
  const { t, te, locale } = useI18n()

  const label = (setting: SettingView) => labelFor(setting.labels, locale.value as LocaleCode)

  const choiceName = (code: string) =>
    te(`settings.choice.${code}`) ? t(`settings.choice.${code}`) : code

  function valueText(setting: SettingView, value: string | null): string {
    if (value === null || value === '') return t('settings.notSet')
    if (setting.type === 'CHOICE') return choiceName(value)
    if (setting.type === 'TIME_LIST') return value.split(/\s*,\s*/).join(', ')
    return value
  }

  return { label, choiceName, valueText }
}

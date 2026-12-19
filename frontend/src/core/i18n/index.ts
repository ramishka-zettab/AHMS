import { createI18n } from 'vue-i18n'
import en from '../../locales/en.json'
import si from '../../locales/si.json'
import ta from '../../locales/ta.json'

export type LocaleCode = 'en' | 'si' | 'ta'

export interface LocaleOption {
  code: LocaleCode
  /** What the switcher button shows: the language written in its own script. */
  label: string
}

export const LOCALES: readonly LocaleOption[] = [
  { code: 'en', label: 'EN' },
  { code: 'si', label: 'සිං' },
  { code: 'ta', label: 'தமி' },
]

export const DEFAULT_LOCALE: LocaleCode = 'en'
export const LOCALE_STORAGE_KEY = 'ahms.locale'

export const messages = { en, si, ta }

export function isLocaleCode(value: unknown): value is LocaleCode {
  return LOCALES.some((locale) => locale.code === value)
}

/** The language this computer last used, or English. Storage can be unavailable or hold junk. */
export function loadSavedLocale(storage: Pick<Storage, 'getItem'> = localStorage): LocaleCode {
  try {
    const saved = storage.getItem(LOCALE_STORAGE_KEY)
    return isLocaleCode(saved) ? saved : DEFAULT_LOCALE
  } catch {
    return DEFAULT_LOCALE
  }
}

export function saveLocale(code: LocaleCode, storage: Pick<Storage, 'setItem'> = localStorage) {
  try {
    storage.setItem(LOCALE_STORAGE_KEY, code)
  } catch {
    // Not saving is harmless: the next start falls back to English.
  }
}

export function createAppI18n(locale: LocaleCode = loadSavedLocale()) {
  return createI18n({
    legacy: false,
    locale,
    fallbackLocale: DEFAULT_LOCALE,
    messages,
  })
}

/** Switch the whole app: the text, the saved choice, and the page language (for fonts and screen readers). */
export function setAppLocale(locale: { value: string }, code: LocaleCode) {
  locale.value = code
  saveLocale(code)
  document.documentElement.lang = code
}

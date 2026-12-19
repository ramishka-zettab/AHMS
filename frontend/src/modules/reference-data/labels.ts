import type { LocaleCode, RefItem, RefLabels } from './types'

/** The label in the chosen language, or the English one when that language has none yet. */
export function labelFor(labels: RefLabels, locale: LocaleCode): string {
  const text = locale === 'en' ? labels.en : labels[locale]
  return text && text.trim() !== '' ? text : labels.en
}

/** Dropdown options for a form field: active items only, in list order, labelled in the chosen language. */
export function toOptions(items: readonly RefItem[], locale: LocaleCode) {
  return items
    .filter((item) => item.active)
    .map((item) => ({ value: item.code, title: labelFor(item.labels, locale) }))
}

import { describe, expect, it } from 'vitest'
import en from './en.json'
import si from './si.json'
import ta from './ta.json'

type Tree = { [key: string]: string | Tree }

function flatten(tree: Tree, prefix = ''): Record<string, string> {
  const out: Record<string, string> = {}
  for (const [key, value] of Object.entries(tree)) {
    const path = prefix ? `${prefix}.${key}` : key
    if (typeof value === 'string') out[path] = value
    else Object.assign(out, flatten(value, path))
  }
  return out
}

const placeholders = (text: string) => (text.match(/\{\w+\}/g) ?? []).sort().join(',')

// Abbreviations and symbols the hospital writes the same way in every language.
const latinOnly = new Set(['duplicates.field.pid', 'duplicates.field.nic', 'settings.unit.PERCENT'])

const locales = { en: flatten(en), si: flatten(si), ta: flatten(ta) }

describe('locale files', () => {
  it.each(['si', 'ta'] as const)('%s has exactly the same keys as en', (code) => {
    expect(Object.keys(locales[code]).sort()).toEqual(Object.keys(locales.en).sort())
  })

  it.each(['en', 'si', 'ta'] as const)('%s has no empty text', (code) => {
    const empty = Object.entries(locales[code]).filter(([, text]) => text.trim() === '')
    expect(empty).toEqual([])
  })

  it.each(['si', 'ta'] as const)('%s keeps the same {placeholders} as en', (code) => {
    for (const [key, text] of Object.entries(locales[code])) {
      expect(placeholders(text), key).toBe(placeholders(locales.en[key]))
    }
  })

  it.each([
    ['si', /[\u0D80-\u0DFF]/],
    ['ta', /[\u0B80-\u0BFF]/],
  ] as const)('%s text is written in its own script', (code, script) => {
    const latin = Object.entries(locales[code]).filter(
      ([key, text]) => !latinOnly.has(key) && !script.test(text),
    )
    expect(latin).toEqual([])
  })
})

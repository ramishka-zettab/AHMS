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
  ] as const)('%s labels are written in their own script', (code, script) => {
    expect(locales[code]['menu.home']).toMatch(script)
    expect(locales[code]['app.name']).toMatch(script)
  })
})

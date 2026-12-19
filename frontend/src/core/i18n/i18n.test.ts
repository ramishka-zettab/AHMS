import { describe, expect, it } from 'vitest'
import { LOCALE_STORAGE_KEY, loadSavedLocale, saveLocale } from './index'

const storageWith = (value: string | null) => ({ getItem: () => value })

describe('saved language', () => {
  it('is English when nothing is saved', () => {
    expect(loadSavedLocale(storageWith(null))).toBe('en')
  })

  it.each(['en', 'si', 'ta'] as const)('restores %s', (code) => {
    expect(loadSavedLocale(storageWith(code))).toBe(code)
  })

  it('falls back to English for an unknown value', () => {
    expect(loadSavedLocale(storageWith('fr'))).toBe('en')
  })

  it('falls back to English when storage throws', () => {
    const broken = {
      getItem: () => {
        throw new Error('blocked')
      },
    }
    expect(loadSavedLocale(broken)).toBe('en')
  })

  it('saves under the documented key and survives a storage that throws', () => {
    const saved: Record<string, string> = {}
    saveLocale('ta', { setItem: (key, value) => (saved[key] = value) })
    expect(saved).toEqual({ [LOCALE_STORAGE_KEY]: 'ta' })
    expect(() =>
      saveLocale('si', {
        setItem: () => {
          throw new Error('full')
        },
      }),
    ).not.toThrow()
  })
})

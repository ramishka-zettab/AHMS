import { describe, expect, it } from 'vitest'
import { labelFor, toOptions } from './labels'
import type { RefItem } from './types'

const mr: RefItem = {
  code: 'MR',
  labels: { en: 'Mr', si: 'මයා', ta: null },
  sortOrder: 10,
  active: true,
}
const old: RefItem = {
  code: 'OLD',
  labels: { en: 'Old', si: null, ta: null },
  sortOrder: 20,
  active: false,
}

describe('reference data labels', () => {
  it('uses the chosen language when it has a label', () => {
    expect(labelFor(mr.labels, 'si')).toBe('මයා')
    expect(labelFor(mr.labels, 'en')).toBe('Mr')
  })

  it('falls back to English when the language has no label or a blank one', () => {
    expect(labelFor(mr.labels, 'ta')).toBe('Mr')
    expect(labelFor({ en: 'Mr', si: '  ', ta: null }, 'si')).toBe('Mr')
  })

  it('makes options from active items only', () => {
    expect(toOptions([mr, old], 'si')).toEqual([{ value: 'MR', title: 'මයා' }])
  })
})

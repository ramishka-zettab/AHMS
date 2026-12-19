import { describe, expect, it } from 'vitest'
import { formatDate, formatDateTime, formatLkr, formatNumber } from './formats'

// 20:00 UTC on 17 Dec is 01:30 on 18 Dec in Colombo (UTC+5:30), so a wrong time zone shows the 17th.
const INSTANT = '2026-12-17T20:00:00Z'

describe('formats', () => {
  it('show dates in Colombo time, not UTC', () => {
    expect(formatDate(INSTANT, 'en')).toContain('18')
    expect(formatDate(INSTANT, 'en')).not.toContain('17')
  })

  it('show the Colombo clock time', () => {
    expect(formatDateTime(INSTANT, 'en')).toMatch(/1:30/)
  })

  it('format LKR with two decimals and thousands separators in every language', () => {
    for (const code of ['en', 'si', 'ta'] as const) {
      expect(formatLkr(1234.5, code), code).toContain('1,234.50')
    }
  })

  it('show a different currency label per language', () => {
    const labels = new Set((['en', 'si', 'ta'] as const).map((code) => formatLkr(1, code)))
    expect(labels.size).toBe(3)
  })

  it('format plain numbers with separators', () => {
    expect(formatNumber(1234567, 'en')).toBe('1,234,567')
  })

  it('produce text in every language for dates', () => {
    for (const code of ['si', 'ta'] as const) {
      expect(formatDate(INSTANT, code), code).toMatch(/2026/)
    }
  })
})

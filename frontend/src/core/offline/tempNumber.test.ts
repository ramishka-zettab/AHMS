import { describe, expect, it } from 'vitest'
import {
  createMemoryCounterStore,
  createTempNumberGenerator,
  formatTempNumber,
  isTempNumber,
  PATIENT_TEMP_SPEC,
} from './tempNumber'

describe('formatTempNumber', () => {
  it('joins prefix, device and a zero-padded counter', () => {
    expect(formatTempNumber({ prefix: 'TMP', width: 4 }, 'REC1', 1)).toBe('TMP-REC1-0001')
    expect(formatTempNumber({ prefix: 'RCP', width: 4 }, 'PH2', 37)).toBe('RCP-PH2-0037')
  })

  it('grows past the width instead of cutting digits', () => {
    expect(formatTempNumber({ prefix: 'TMP', width: 4 }, 'REC1', 12345)).toBe('TMP-REC1-12345')
  })

  it('refuses a counter that is not a positive whole number', () => {
    for (const bad of [0, -1, 1.5, Number.NaN]) {
      expect(() => formatTempNumber(PATIENT_TEMP_SPEC, 'REC1', bad)).toThrow()
    }
  })

  it('refuses a device name that is not a registered short name', () => {
    for (const bad of ['', 'rec1', 'REC-1', '1REC', 'A'.repeat(21)]) {
      expect(() => formatTempNumber(PATIENT_TEMP_SPEC, bad, 1)).toThrow()
    }
  })
})

describe('isTempNumber', () => {
  it('recognises numbers made by formatTempNumber', () => {
    expect(isTempNumber(PATIENT_TEMP_SPEC, 'TMP-REC1-0001')).toBe(true)
    expect(isTempNumber(PATIENT_TEMP_SPEC, 'TMP-PH2-123456')).toBe(true)
  })

  it('does not take a permanent number or another document for one', () => {
    expect(isTempNumber(PATIENT_TEMP_SPEC, 'PID000001')).toBe(false)
    expect(isTempNumber(PATIENT_TEMP_SPEC, 'RCP-REC1-0001')).toBe(false)
    expect(isTempNumber(PATIENT_TEMP_SPEC, 'TMP-REC1-')).toBe(false)
  })
})

describe('createTempNumberGenerator', () => {
  it('counts per document type, starting at 1, never repeating', async () => {
    const gen = createTempNumberGenerator('REC1', createMemoryCounterStore())
    const specs = { PATIENT: PATIENT_TEMP_SPEC, RECEIPT: { prefix: 'RCP', width: 4 } }

    expect(await gen.next('PATIENT', specs.PATIENT)).toBe('TMP-REC1-0001')
    expect(await gen.next('PATIENT', specs.PATIENT)).toBe('TMP-REC1-0002')
    expect(await gen.next('RECEIPT', specs.RECEIPT)).toBe('RCP-REC1-0001')
    expect(await gen.next('PATIENT', specs.PATIENT)).toBe('TMP-REC1-0003')
  })

  it('gives two callers at once two different numbers', async () => {
    const gen = createTempNumberGenerator('REC1', createMemoryCounterStore())

    const numbers = await Promise.all(
      Array.from({ length: 20 }, () => gen.next('PATIENT', PATIENT_TEMP_SPEC)),
    )

    expect(new Set(numbers).size).toBe(20)
  })

  it('continues from a store that already holds a counter', async () => {
    const store = createMemoryCounterStore({ PATIENT: 41 })
    const gen = createTempNumberGenerator('REC1', store)

    expect(await gen.next('PATIENT', PATIENT_TEMP_SPEC)).toBe('TMP-REC1-0042')
  })

  it('refuses a device name that is not a short name', () => {
    expect(() => createTempNumberGenerator('rec 1', createMemoryCounterStore())).toThrow()
  })
})

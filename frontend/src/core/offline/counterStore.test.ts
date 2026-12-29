import { beforeEach, describe, expect, it } from 'vitest'
import { resetOfflineStore } from '../../test/offline'
import { createIdbCounterStore } from './counterStore'
import { closeDb } from './db'
import { createTempNumberGenerator, PATIENT_TEMP_SPEC } from './tempNumber'

describe('counter store on disk', () => {
  beforeEach(resetOfflineStore)

  const generator = () => createTempNumberGenerator('REC1', createIdbCounterStore())

  it('continues after closing and reopening', async () => {
    expect(await generator().next('PATIENT', PATIENT_TEMP_SPEC)).toBe('TMP-REC1-0001')
    await closeDb()
    expect(await generator().next('PATIENT', PATIENT_TEMP_SPEC)).toBe('TMP-REC1-0002')
  })

  it('gives twenty callers at once twenty different numbers', async () => {
    const numbers = await Promise.all(
      Array.from({ length: 20 }, () => generator().next('PATIENT', PATIENT_TEMP_SPEC)),
    )
    expect(new Set(numbers).size).toBe(20)
  })

  it('counts each document type by itself', async () => {
    const store = createIdbCounterStore()
    expect([
      await store.next('PATIENT'),
      await store.next('RECEIPT'),
      await store.next('PATIENT'),
    ]).toEqual([1, 1, 2])
  })
})

import { describe, expect, it } from 'vitest'
import {
  decryptJson,
  deriveWrappingKey,
  encryptJson,
  generateDataKey,
  newSalt,
  unwrapDataKey,
  wrapDataKey,
  WrongPasswordError,
} from './crypto'

// The real count is checked in vault.test.ts; a small one keeps these quick.
const ROUNDS = 1000
const AAD = ['records', 'u1', 'patient', '7']

describe('offline crypto', () => {
  async function wrapped(password: string) {
    const salt = newSalt()
    const kek = await deriveWrappingKey(password, salt, ROUNDS)
    const key = await generateDataKey()
    return { salt, kek, box: await wrapDataKey(key, kek, AAD) }
  }

  it('round trips a value through a key unwrapped with the same password', async () => {
    const { salt, kek, box } = await wrapped('pw')
    const key = await unwrapDataKey(box, kek, AAD)
    const sealed = await encryptJson(key, { name: 'Nimali' }, AAD)
    const again = await unwrapDataKey(box, await deriveWrappingKey('pw', salt, ROUNDS), AAD)
    expect(await decryptJson(again, sealed, AAD)).toEqual({ name: 'Nimali' })
  })

  it('refuses a wrong password', async () => {
    const { salt, box } = await wrapped('pw')
    const wrong = await deriveWrappingKey('other', salt, ROUNDS)
    await expect(unwrapDataKey(box, wrong, AAD)).rejects.toBeInstanceOf(WrongPasswordError)
  })

  it('refuses a changed byte, or a row moved to another key', async () => {
    const key = await generateDataKey()
    const sealed = await encryptJson(key, { a: 1 }, AAD)
    const changed = { ...sealed, data: sealed.data.slice() }
    changed.data[0]! ^= 1
    await expect(decryptJson(key, changed, AAD)).rejects.toThrow()
    await expect(decryptJson(key, sealed, ['records', 'u1', 'patient', '8'])).rejects.toThrow()
  })

  it('never encrypts the same value the same way twice', async () => {
    const key = await generateDataKey()
    const [a, b] = [await encryptJson(key, 'x', AAD), await encryptJson(key, 'x', AAD)]
    expect(a.iv).not.toEqual(b.iv)
    expect(a.data).not.toEqual(b.data)
  })

  it('gives an unwrapped key that cannot be exported', async () => {
    const { kek, box } = await wrapped('pw')
    const key = await unwrapDataKey(box, kek, AAD)
    await expect(crypto.subtle.exportKey('raw', key)).rejects.toThrow()
  })
})

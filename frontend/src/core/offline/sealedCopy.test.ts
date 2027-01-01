import { beforeAll, describe, expect, it } from 'vitest'
import { testRecoveryKey } from '../../test/offline'
import { sealCopy } from './sealedCopy'

const binding = { deviceId: 'REC1', seq: 12, idempotencyKey: 'k-1', authorId: '7' }
const content = {
  type: 'patient.register',
  // Spacing and key order as stored: the server compares a hash of the payload.
  payload: '{"b":1,"a":"නිමල්"}',
  eventAt: '2026-12-18T08:00:00.000Z',
  enteredAt: '2026-12-18T08:05:00.000Z',
  previousSeq: 9,
}

let key: Awaited<ReturnType<typeof testRecoveryKey>>

describe('sealed copy', () => {
  beforeAll(async () => {
    key = await testRecoveryKey()
  })

  it('opens to what the server reads, with the payload text unchanged', async () => {
    const copy = await sealCopy(key.info, binding, content)
    expect(copy.keyId).toBe('key-1')
    expect(await key.open(copy, binding)).toBe(
      '{"type":"patient.register","payload":{"b":1,"a":"නිමල්"},' +
        '"eventAt":"2026-12-18T08:00:00.000Z","enteredAt":"2026-12-18T08:05:00.000Z","previousSeq":9}',
    )
  })

  it.each([
    ['computer', { deviceId: 'REC2' }],
    ['number', { seq: 13 }],
    ['key', { idempotencyKey: 'k-2' }],
    ['author', { authorId: '8' }],
  ])('does not open for another %s', async (_name, other) => {
    const copy = await sealCopy(key.info, binding, content)
    await expect(key.open(copy, { ...binding, ...other })).rejects.toThrow()
  })

  it('never seals the same way twice', async () => {
    const first = await sealCopy(key.info, binding, content)
    const second = await sealCopy(key.info, binding, content)
    expect(second.iv).not.toBe(first.iv)
    expect(second.data).not.toBe(first.data)
    expect(second.wrappedKey).not.toBe(first.wrappedKey)
  })
})

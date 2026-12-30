/** AHMS-273: a waiting entry has a copy only the server can open, and someone else can send it for review. */
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { dumpDatabase, resetOfflineStore, testRecoveryKey } from '../../test/offline'
import { ApiRequestError, NETWORK_ERROR, UNKNOWN_ERROR } from '../http/apiError'
import { request, transaction } from './db'
import { saveDevice, saveUploadPolicy } from './device'
import { getRecord, putRecord } from './localStore'
import { addEntry, countUnsent, listEntries, readEntry, sealWaiting } from './outbox'
import type { UploadChange, UploadResult } from './uploadApi'
import { createUploader, uploadState } from './uploader'
import {
  closeVault,
  HandOverNeededError,
  openVault,
  PendingEntriesError,
  replaceVault,
} from './vault'

const A = { id: '1', username: 'a.perera' }
const B = { id: '2', username: 'b.silva' }
const HOUR_MS = 3_600_000

let key: Awaited<ReturnType<typeof testRecoveryKey>>
let newKey: Awaited<ReturnType<typeof testRecoveryKey>>
const policy = (recoveryKey: { id: string; publicKey: string } | null = key.info) =>
  saveUploadPolicy({ warnAfterHours: 4, reviewAfterHours: 24, recoveryKey })

const register = (n = 1) =>
  addEntry({
    entity: 'patient',
    type: 'patient.register',
    payload: { tempNumber: `TMP-REC1-${n}`, registration: { firstName: `Secretname${n}` } },
  })

const answer = (change: UploadChange, extra: Partial<UploadResult> = {}): UploadResult => ({
  seq: change.seq,
  status: change.sealed ? 'HELD' : 'APPLIED',
  code: null,
  entityId: change.sealed ? null : `PID${change.seq}`,
  replayed: false,
  ...extra,
})
type Extra = Partial<UploadResult>
const answering =
  (of: (change: UploadChange) => Extra) =>
  async (_user: string, _device: string, changes: UploadChange[]) => ({
    results: changes.map((c) => answer(c, of(c))),
  })

const send = vi.fn(answering(() => ({})))
let signedIn: string | null
let uploader: ReturnType<typeof createUploader>

const rows = () => listEntries()
const statuses = async () => (await rows()).map((e) => e.status)
const sent = () => send.mock.calls.flatMap((call) => call[2])
const copiesSent = () => sent().filter((c) => c.sealed)

async function signInAs(user: typeof A, password = 'pw') {
  await openVault(user, password)
  signedIn = user.id
}

/** Makes every waiting entry look saved this long ago. */
async function age(hours: number) {
  const savedAt = new Date(Date.now() - hours * HOUR_MS).toISOString()
  await transaction(['outbox'], 'readwrite', async (tx) => {
    const store = tx.objectStore('outbox')
    for (const row of await request(store.getAll())) store.put({ ...row, savedAt })
  })
}

/** A saves `count` entries, they wait a day, and B signs in. */
async function stuckEntriesOfA(count: number) {
  for (let n = 1; n <= count; n++) await register(n)
  await age(25)
  await signInAs(B)
}

describe('copies for review', () => {
  beforeAll(async () => {
    key = await testRecoveryKey('key-1')
    newKey = await testRecoveryKey('key-2')
  })
  beforeEach(async () => {
    vi.restoreAllMocks()
    send.mockReset().mockImplementation(answering(() => ({})))
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
    await policy()
    await signInAs(A)
    uploader = createUploader({ send, session: () => signedIn, online: () => true })
  })
  afterEach(() => uploader.stop())

  describe('saving', () => {
    it('gives each entry a copy of exactly what a readable upload sends', async () => {
      await register(1)
      await register(2)
      const [, row] = await rows()
      const entry = await readEntry(row!)
      const opened = await key.open(row!.copy!, {
        deviceId: 'REC1',
        seq: 2,
        idempotencyKey: entry.idempotencyKey,
        authorId: '1',
      })
      expect(opened).toBe(
        `{"type":"patient.register","payload":${entry.payload},"eventAt":"${entry.eventAt}",` +
          `"enteredAt":"${entry.createdAt}","previousSeq":1}`,
      )
    })

    it('names the same user’s previous entry, not a colleague’s', async () => {
      await register(1)
      await signInAs(B)
      await register(2)
      await signInAs(A)
      await register(3)
      const last = (await rows())[2]!
      const opened = await key.open(last.copy!, {
        deviceId: 'REC1',
        seq: 3,
        idempotencyKey: last.idempotencyKey,
        authorId: '1',
      })
      expect(JSON.parse(opened).previousSeq).toBe(1)
    })

    it('leaves nothing readable on disk', async () => {
      await register(1)
      expect(await dumpDatabase()).not.toContain('Secretname')
    })

    it.each([
      ['the server has no key', () => policy(null)],
      ['the key cannot be used', () => policy({ id: 'bad', publicKey: 'AAAA' })],
    ])('still saves, without a copy, when %s', async (_name, arrange) => {
      await arrange()
      await register(1)
      expect((await rows())[0]!.copy).toBeUndefined()
      expect(await statuses()).toEqual(['PENDING'])
    })

    it('seals an entry saved before there was a key once, when its author is there', async () => {
      await policy(null)
      await register(1)
      await policy()
      await sealWaiting()
      const copy = (await rows())[0]!.copy
      expect(copy?.keyId).toBe('key-1')
      await sealWaiting()
      expect((await rows())[0]!.copy).toEqual(copy)
    })

    it('does not seal another user’s entry', async () => {
      await policy(null)
      await register(1)
      await policy()
      await signInAs(B)
      await sealWaiting()
      expect((await rows())[0]!.copy).toBeUndefined()
    })

    it('keeps its copy when the key changes, as the server still opens it', async () => {
      await register(1)
      const copy = (await rows())[0]!.copy
      await policy(newKey.info)
      await sealWaiting()
      expect((await rows())[0]!.copy).toEqual(copy)
    })

    it('seals again only when the server could not open the copy and has a new key', async () => {
      await stuckEntriesOfA(1)
      send.mockImplementation(answering(() => ({ status: 'NOT_PROCESSED', code: 'CANNOT_OPEN' })))
      await uploader.run()
      expect(uploadState.status).toBe('attention')
      const copy = (await rows())[0]!.copy
      await signInAs(A)
      await sealWaiting()
      expect((await rows())[0]!.copy).toEqual(copy)
      await policy(newKey.info)
      await sealWaiting()
      expect((await rows())[0]!.copy?.keyId).toBe('key-2')
    })
  })

  describe('a colleague’s session', () => {
    it('sends a stuck entry as its copy and nothing readable', async () => {
      await stuckEntriesOfA(1)
      await uploader.run()
      const row = (await rows())[0]!
      expect(send.mock.calls[0]!.slice(0, 2)).toEqual(['2', 'REC1'])
      expect(sent()).toEqual([
        { seq: 1, idempotencyKey: row.idempotencyKey, enteredBy: '1', sealed: row.copy },
      ])
      expect(row).toMatchObject({ status: 'PENDING', held: true })
    })

    it('leaves an entry that has not waited long enough', async () => {
      await register(1)
      await age(23)
      await signInAs(B)
      await uploader.run()
      expect(send).not.toHaveBeenCalled()
      expect(uploadState).toMatchObject({ status: 'waiting', waitingFor: 'a.perera' })
    })

    it('sends nothing when the server has no key any more', async () => {
      await stuckEntriesOfA(1)
      await policy(null)
      await uploader.run()
      expect(send).not.toHaveBeenCalled()
    })

    it('sends an author’s entries oldest first, one at a time, and the same copy again', async () => {
      await stuckEntriesOfA(2)
      await uploader.run()
      const first = copiesSent()
      expect(first.map((c) => c.seq)).toEqual([1, 2])
      expect(send).toHaveBeenCalledTimes(2)
      await uploader.run()
      expect(copiesSent().slice(2)).toEqual(first)
      expect(await statuses()).toEqual(['PENDING', 'PENDING'])
      expect(uploadState).toMatchObject({ status: 'idle', waitingFor: null, pending: 2 })
    })

    it('uploads its own work as before, after the copies', async () => {
      await stuckEntriesOfA(1)
      await register(2)
      await uploader.run()
      expect(sent().map((c) => [c.seq, c.enteredBy, !!c.sealed])).toEqual([
        [1, '1', true],
        [2, '2', false],
      ])
      expect(sent()[1]).not.toHaveProperty('sealed')
      expect(await statuses()).toEqual(['PENDING', 'UPLOADED'])
    })

    it.each([
      ['REJECTED', 'SEQUENCE_ALREADY_USED', 'attention'],
      ['REJECTED', 'IDEMPOTENCY_KEY_REUSED', 'attention'],
      ['NOT_PROCESSED', 'CANNOT_OPEN', 'attention'],
      ['NOT_PROCESSED', 'SEQUENCE_GAP', 'waiting'],
      ['ERROR', 'SERVER_ERROR', 'idle'],
    ] as const)(
      'keeps the entry on %s %s, holds back that author’s later ones and goes on with its own',
      async (status, code, shown) => {
        await stuckEntriesOfA(2)
        await register(3)
        send.mockImplementation(answering((c) => (c.sealed ? { status, code } : {})))
        await uploader.run()
        expect(copiesSent().map((c) => c.seq)).toEqual([1])
        expect(await statuses()).toEqual(['PENDING', 'PENDING', 'UPLOADED'])
        expect((await rows())[0]!.held).toBeUndefined()
        expect(uploadState.status).toBe(shown)
      },
    )

    it.each([
      ['no answer', new ApiRequestError(0, NETWORK_ERROR)],
      ['HTTP 400', new ApiRequestError(400, UNKNOWN_ERROR)],
    ])('keeps the entry after %s', async (_name, failure) => {
      await stuckEntriesOfA(1)
      send.mockRejectedValue(failure)
      await uploader.run()
      expect(await statuses()).toEqual(['PENDING'])
    })

    it('records a refusal by review, keeping the entry’s content', async () => {
      await stuckEntriesOfA(1)
      send.mockImplementation(
        answering(() => ({ status: 'REJECTED', code: 'REFUSED_BY_REVIEW', replayed: true })),
      )
      await uploader.run()
      const row = (await rows())[0]!
      expect(row).toMatchObject({ status: 'REJECTED', code: 'REFUSED_BY_REVIEW' })
      expect(row.copy).toBeUndefined()
      await signInAs(A)
      expect((await readEntry(row)).payload).toContain('Secretname1')
    })

    it('marks an approved entry, and its author takes the answer in later', async () => {
      await putRecord('patient', 'p', { pid: 'TMP-REC1-1' })
      await register(1)
      await age(25)
      await signInAs(B)
      send.mockImplementation(answering(() => ({ status: 'APPLIED', replayed: true })))
      await uploader.run()
      expect((await rows())[0]).toMatchObject({ status: 'UPLOADED', takeIn: true })
      expect((await rows())[0]!.copy).toBeUndefined()

      send.mockClear()
      send.mockImplementation(
        answering(() => ({ status: 'APPLIED', replayed: true, entityId: 'PID9' })),
      )
      await signInAs(A)
      await uploader.run()
      expect(sent()).toHaveLength(1)
      expect(sent()[0]).toMatchObject({ seq: 1, previousSeq: 0, enteredBy: '1' })
      expect(sent()[0]!.sealed).toBeUndefined()
      const row = (await rows())[0]!
      expect(row.takeIn).toBeUndefined()
      expect(await readEntry(row)).toMatchObject({ status: 'UPLOADED', resultId: 'PID9' })
      expect((await readEntry(row)).payload).toBeUndefined()
      expect(await getRecord('patient', 'p')).toEqual({ pid: 'PID9' })
    })

    it('puts an entry back to waiting if the server settled other content under its key', async () => {
      await stuckEntriesOfA(1)
      send.mockImplementation(answering(() => ({ status: 'APPLIED', replayed: true })))
      await uploader.run()
      send.mockImplementation(
        answering(() => ({ status: 'REJECTED', code: 'IDEMPOTENCY_KEY_REUSED' })),
      )
      await signInAs(A)
      await uploader.run()
      expect((await rows())[0]).toMatchObject({ status: 'PENDING' })
      expect((await readEntry((await rows())[0]!)).payload).toContain('Secretname1')
      expect(uploadState.status).toBe('attention')
    })

    it('is followed by the author, who sends held entries readably', async () => {
      await stuckEntriesOfA(2)
      await uploader.run()
      send.mockClear()
      await signInAs(A)
      await uploader.run()
      expect(sent().map((c) => [c.seq, c.previousSeq, !!c.sealed])).toEqual([
        [1, 0, false],
        [2, 1, false],
      ])
      expect(await statuses()).toEqual(['UPLOADED', 'UPLOADED'])
      expect((await rows()).some((r) => r.held || r.copy)).toBe(false)
    })
  })

  describe('an author who forgot the previous password', () => {
    async function forget() {
      closeVault()
      signedIn = A.id
      expect(await openVault(A, 'new password')).toBe('previous-password-needed')
    }

    it('is asked to confirm, then keeps the entries and hands over their copies', async () => {
      await register(1)
      await register(2)
      await forget()
      await expect(replaceVault()).rejects.toThrow(HandOverNeededError)
      expect((await rows()).some((r) => r.handOver)).toBe(false)
      await replaceVault(true)
      await register(3)
      await uploader.run()
      expect(sent().map((c) => [c.seq, c.previousSeq, !!c.sealed])).toEqual([
        [1, undefined, true],
        [2, undefined, true],
        [3, 2, false],
      ])
      expect(sent()[0]).not.toHaveProperty('payload')
      expect(await statuses()).toEqual(['PENDING', 'PENDING', 'UPLOADED'])
    })

    it('learns that they were approved, though it cannot read them', async () => {
      await register(1)
      await forget()
      await replaceVault(true)
      send.mockImplementation(answering(() => ({ status: 'APPLIED', replayed: true })))
      await uploader.run()
      expect((await rows())[0]).toMatchObject({ status: 'UPLOADED' })
      expect((await rows())[0]!.takeIn).toBeUndefined()
    })

    it('can pull again while the handed-over entries wait', async () => {
      await register(1)
      await forget()
      await replaceVault(true)
      expect(await countUnsent('1')).toBe(0)
    })

    it.each([
      [
        'an entry has no copy',
        () =>
          policy(null)
            .then(() => register(2))
            .then(() => policy()),
      ],
      ['the server has no key', () => policy(null)],
    ])('is still refused when %s', async (_name, arrange) => {
      await register(1)
      await arrange()
      await forget()
      await expect(replaceVault(true)).rejects.toThrow(PendingEntriesError)
      expect((await rows()).some((r) => r.handOver)).toBe(false)
    })

    it('is still refused when the server could not open a copy', async () => {
      await stuckEntriesOfA(1)
      send.mockImplementation(answering(() => ({ status: 'NOT_PROCESSED', code: 'CANNOT_OPEN' })))
      await uploader.run()
      await forget()
      await expect(replaceVault(true)).rejects.toThrow(PendingEntriesError)
    })
  })
})

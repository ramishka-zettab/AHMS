import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { resetOfflineStore } from '../../test/offline'
import { ApiRequestError, NETWORK_ERROR, UNKNOWN_ERROR } from '../http/apiError'
import { saveDevice } from './device'
import { getRecord, putRecord } from './localStore'
import { addEntry, listEntries } from './outbox'
import type { UploadChange, UploadResult } from './uploadApi'
import { BATCH_SIZE, createUploader, RETRY_FIRST_MS, uploadState } from './uploader'
import { closeVault, openVault } from './vault'

const A = { id: 'u1', username: 'a.perera' }
const B = { id: 'u2', username: 'b.silva' }

const register = (n = 1) =>
  addEntry({
    entity: 'patient',
    type: 'patient.register',
    payload: { tempNumber: `TMP-REC1-${n}`, registration: { firstName: `Secretname${n}` } },
  })

const result = (seq: number, extra: Partial<UploadResult> = {}): UploadResult => ({
  seq,
  status: 'APPLIED',
  code: null,
  entityId: `PID${seq}`,
  replayed: false,
  ...extra,
})
const applied = async (_user: string, _device: string, changes: UploadChange[]) => ({
  results: changes.map((c) => result(c.seq)),
})

const send = vi.fn(applied)
let signedIn: string | null
let online: boolean
let uploader: ReturnType<typeof createUploader>

const statuses = async () => (await listEntries()).map((e) => e.status)
const sentSeqs = () => send.mock.calls.map((call) => call[2].map((c) => c.seq))
const http = (status: number) => new ApiRequestError(status, UNKNOWN_ERROR)

describe('uploader', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    send.mockReset().mockImplementation(applied)
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
    await openVault(A, 'pw')
    signedIn = 'u1'
    online = true
    uploader = createUploader({ send, session: () => signedIn, online: () => online })
  })
  afterEach(() => {
    uploader.stop()
    vi.useRealTimers()
  })

  it('sends a change as the upload API expects it, and marks it uploaded', async () => {
    const entry = await register()
    await uploader.run()
    expect(send).toHaveBeenCalledWith('u1', 'REC1', [
      {
        seq: 1,
        previousSeq: 0,
        idempotencyKey: entry.idempotencyKey,
        type: 'patient.register',
        eventAt: entry.eventAt,
        enteredAt: entry.createdAt,
        payload: JSON.parse(entry.payload!),
        enteredBy: 'u1',
      },
    ])
    expect(await statuses()).toEqual(['UPLOADED'])
    expect(uploadState).toMatchObject({ status: 'idle', pending: 0, waitingFor: null })
    expect(uploadState.lastUploadAt).not.toBeNull()
  })

  it('swaps the temporary number of a registered patient in the records', async () => {
    await putRecord('patient', 'p', { pid: 'TMP-REC1-1' })
    await register()
    await uploader.run()
    expect(await getRecord('patient', 'p')).toEqual({ pid: 'PID1' })
  })

  it('swaps the temporary number of an uploaded prescription for its RX number', async () => {
    await putRecord('note', '1', { rx: 'RX-REC1-0001' })
    await addEntry({
      entity: 'prescription',
      type: 'pharmacy.prescription',
      payload: { tempNumber: 'RX-REC1-0001' },
    })
    send.mockImplementationOnce(async (_user, _device, changes) => ({
      results: changes.map((c) => result(c.seq, { entityId: 'RX-000007' })),
    }))

    await uploader.run()

    expect(await getRecord('note', '1')).toEqual({ rx: 'RX-000007' })
  })

  it('says when a run has ended, also a run started by the retry timer', async () => {
    const drained = vi.fn()
    uploader = createUploader({ send, session: () => signedIn, online: () => online, drained })
    await register()
    send.mockRejectedValueOnce(http(503))
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    await uploader.run()
    expect(drained).toHaveBeenCalledTimes(1)
    await vi.advanceTimersByTimeAsync(RETRY_FIRST_MS)
    vi.useRealTimers()
    await uploader.settled()
    expect(await statuses()).toEqual(['UPLOADED'])
    expect(drained).toHaveBeenCalledTimes(2)
  })

  it('treats a replayed APPLIED as uploaded', async () => {
    await register()
    send.mockResolvedValueOnce({ results: [result(1, { replayed: true })] })
    await uploader.run()
    expect(await statuses()).toEqual(['UPLOADED'])
  })

  it('records a refusal and goes on', async () => {
    await register(1)
    await register(2)
    send.mockResolvedValueOnce({
      results: [result(1, { status: 'REJECTED', code: 'FORBIDDEN', entityId: null }), result(2)],
    })
    await uploader.run()
    expect(await statuses()).toEqual(['REJECTED', 'UPLOADED'])
    expect((await listEntries())[0]!.code).toBe('FORBIDDEN')
  })

  it.each([
    ['REJECTED', 'SEQUENCE_ALREADY_USED'],
    ['REJECTED', 'IDEMPOTENCY_KEY_REUSED'],
    ['NOT_PROCESSED', 'SEQUENCE_GAP'],
  ] as const)('keeps the entry and asks for attention on %s %s', async (status, code) => {
    await register()
    send.mockResolvedValueOnce({ results: [result(1, { status, code, entityId: null })] })
    await uploader.run()
    expect(await statuses()).toEqual(['PENDING'])
    expect(uploadState.status).toBe('attention')
    expect(send).toHaveBeenCalledTimes(1)
  })

  it.each([400, 403])('keeps the entry and asks for attention on HTTP %s', async (status) => {
    await register()
    send.mockRejectedValueOnce(http(status))
    await uploader.run()
    expect(await statuses()).toEqual(['PENDING'])
    expect(uploadState.status).toBe('attention')
  })

  it.each([
    ['ERROR', 'SERVER_ERROR'],
    ['NOT_PROCESSED', 'EARLIER_CHANGE_STOPPED'],
  ] as const)('retries later after %s %s', async (status, code) => {
    await register()
    send.mockResolvedValueOnce({ results: [result(1, { status, code, entityId: null })] })
    await uploader.run()
    expect(await statuses()).toEqual(['PENDING'])
    expect(uploadState.status).toBe('idle')
    expect(send).toHaveBeenCalledTimes(1)
  })

  it.each([
    ['HTTP 503', new ApiRequestError(503, UNKNOWN_ERROR)],
    ['no answer', new ApiRequestError(0, NETWORK_ERROR)],
  ])('retries after %s, waiting longer each time', async (_name, failure) => {
    await register()
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    send.mockRejectedValue(failure)
    await uploader.run()
    const sends = async (ms: number) => {
      await vi.advanceTimersByTimeAsync(ms)
      await uploader.settled()
      return send.mock.calls.length
    }
    expect(await sends(RETRY_FIRST_MS - 1)).toBe(1)
    expect(await sends(1)).toBe(2)
    expect(await sends(RETRY_FIRST_MS)).toBe(2) // the second wait is twice as long
    expect(await sends(RETRY_FIRST_MS)).toBe(3)
    expect(await statuses()).toEqual(['PENDING'])
  })

  it('stops on HTTP 401 without retrying once the session is refused', async () => {
    await register()
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    send.mockImplementation(async () => {
      signedIn = null // a refused renewal signs out, or marks the locked session refused
      throw http(401)
    })
    await uploader.run()
    expect(vi.getTimerCount()).toBe(0)
    expect(await statuses()).toEqual(['PENDING'])
  })

  it('retries after HTTP 401 while the author is still signed in', async () => {
    await register()
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    send.mockRejectedValueOnce(http(401))
    await uploader.run()
    await vi.advanceTimersByTimeAsync(RETRY_FIRST_MS)
    await uploader.settled()
    expect(await statuses()).toEqual(['UPLOADED'])
  })

  it('sends in batches of 25, in order', async () => {
    for (let n = 1; n <= BATCH_SIZE + 5; n++) await register(n)
    await uploader.run()
    const seqs = sentSeqs()
    expect(seqs.map((batch) => batch.length)).toEqual([25, 5])
    expect(seqs.flat()).toEqual(Array.from({ length: 30 }, (_, i) => i + 1))
  })

  it('uploads past another user’s waiting entry, then says whom that one waits for', async () => {
    await register(1)
    await openVault(B, 'b')
    await register(2)
    await openVault(A, 'pw')
    await register(3)
    await uploader.run()
    expect(sentSeqs()).toEqual([[1, 3]])
    expect(await statuses()).toEqual(['UPLOADED', 'PENDING', 'UPLOADED'])
    expect(uploadState).toMatchObject({ status: 'waiting', waitingFor: 'b.silva', pending: 1 })
  })

  it('names each change’s previous number of the same user, across batches and runs', async () => {
    const previous = () =>
      send.mock.calls.flatMap((call) => call[2].map((c) => [c.seq, c.previousSeq]))
    await register(1)
    await openVault(B, 'b')
    await register(2)
    await openVault(A, 'pw')
    await register(3)
    await register(4)
    await uploader.run()
    await register(5)
    await uploader.run()
    expect(previous()).toEqual([
      [1, 0],
      [3, 1],
      [4, 3],
      [5, 4],
    ])
  })

  it('sends nothing when the user changes between building and sending', async () => {
    await register()
    const session = vi.fn<() => string | null>().mockReturnValueOnce('u1').mockReturnValue('u2')
    uploader = createUploader({ send, session, online: () => true })
    await uploader.run()
    expect(send).not.toHaveBeenCalled()
    expect(await statuses()).toEqual(['PENDING'])
  })

  it.each([
    ['locked', () => closeVault()],
    ['signed out or locked', () => (signedIn = null)],
    ['offline', () => (online = false)],
  ])('sends nothing while %s', async (_name, arrange) => {
    await register()
    arrange()
    await uploader.run()
    expect(send).not.toHaveBeenCalled()
    expect(uploadState.pending).toBe(1)
  })

  it('settles once when an answer is lost and the change is sent again', async () => {
    await register()
    send.mockRejectedValueOnce(new ApiRequestError(0, NETWORK_ERROR))
    await uploader.run()
    send.mockResolvedValueOnce({ results: [result(1, { replayed: true })] })
    await uploader.run()
    expect(send.mock.calls[1]![2]).toEqual(send.mock.calls[0]![2])
    expect(await statuses()).toEqual(['UPLOADED'])
  })

  it('leaves the entry waiting when the store is locked before the answer arrives', async () => {
    await register()
    send.mockImplementationOnce(async (...args) => {
      closeVault()
      return applied(...args)
    })
    await uploader.run()
    expect(await statuses()).toEqual(['PENDING'])
  })

  it('sends once when two uploaders run at once', async () => {
    await register()
    const other = createUploader({ send, session: () => signedIn, online: () => online })
    await Promise.all([uploader.run(), other.run(), uploader.run()])
    expect(send).toHaveBeenCalledTimes(1)
  })

  it('writes no payload to the console', async () => {
    const consoles = (['log', 'info', 'warn', 'error', 'debug'] as const).map((method) =>
      vi.spyOn(console, method),
    )
    await register()
    send.mockRejectedValueOnce(new Error('boom Secretname1'))
    await uploader.run()
    await uploader.run()
    const written = JSON.stringify(consoles.flatMap((spy) => spy.mock.calls))
    expect(written).not.toContain('Secretname')
  })
})

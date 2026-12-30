import { beforeEach, describe, expect, it, vi } from 'vitest'
import { dumpDatabase, resetOfflineStore } from '../../test/offline'
import { saveDevice } from './device'
import { getRecord, listRecords, putRecord } from './localStore'
import { addEntry, noteEntry, settleEntry } from './outbox'
import { createPuller, type PullPage } from './pull'
import { closeVault, openVault } from './vault'

const A = { id: 'u1', username: 'a.perera' }
const B = { id: 'u2', username: 'b.silva' }

const patient = (id: number, firstName: string, changedAt = '2026-12-01T00:00:00Z') => ({
  entity: 'patient',
  id,
  changedAt,
  data: { firstName },
})
const page = (extra: Partial<PullPage> = {}): PullPage => ({
  cursor: 'c1',
  reset: false,
  hasMore: false,
  window: { historyMonths: 12, from: '2026-01-01T00:00:00Z' },
  changes: [],
  snapshots: null,
  ...extra,
})

const fetchPage = vi.fn<(user: string, device: string, since?: string) => Promise<PullPage>>()
let signedIn: string | null
let online: boolean
let puller: ReturnType<typeof createPuller>

const names = async () =>
  (await listRecords<{ firstName: string }>('patient')).map((r) => r.value.firstName).sort()
const pull = async (...pages: PullPage[]) => {
  for (const next of pages) fetchPage.mockResolvedValueOnce(next)
  await puller.run()
}
const register = () => addEntry({ entity: 'patient', type: 'patient.register', payload: {} })

describe('pull', () => {
  beforeEach(async () => {
    fetchPage.mockReset().mockImplementation(async () => page())
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
    await openVault(A, 'pw')
    signedIn = 'u1'
    online = true
    puller = createPuller({ fetch: fetchPage, session: () => signedIn, online: () => online })
  })

  it('stores the records, reference data and settings, and nothing readable', async () => {
    await pull(
      page({
        changes: [patient(7, 'Secretname')],
        snapshots: { referenceData: { lists: ['ref'] }, settings: [{ key: 'k' }] },
      }),
    )
    expect(fetchPage).toHaveBeenCalledWith('u1', 'REC1', undefined)
    expect(await getRecord('patient', '7')).toEqual({ firstName: 'Secretname' })
    expect(await getRecord('snapshot', 'referenceData')).toEqual({ lists: ['ref'] })
    expect(await getRecord('snapshot', 'settings')).toEqual([{ key: 'k' }])
    expect(await dumpDatabase()).not.toContain('Secretname')
  })

  it('stores each module’s list, and empties it when the server no longer allows it', async () => {
    const snapshots = (opdDoctors: unknown) => ({
      referenceData: {},
      settings: [],
      modules: { opdDoctors },
    })
    await pull(page({ snapshots: snapshots({ doctors: [{ doctorId: 1 }] }) }))
    expect(await getRecord('snapshot', 'opdDoctors')).toEqual({ doctors: [{ doctorId: 1 }] })

    await pull(page({ cursor: 'c2', snapshots: snapshots(null) }))
    expect(await getRecord('snapshot', 'opdDoctors')).toBeNull()
  })

  it('follows the cursor until there is no more, and sends it on the next pull', async () => {
    await pull(
      page({ cursor: 'c1', hasMore: true, changes: [patient(1, 'One')] }),
      page({ cursor: 'c2', changes: [patient(2, 'Two')] }),
    )
    await pull(page({ cursor: 'c3', changes: [patient(1, 'Uno')] }))
    expect(fetchPage.mock.calls.map((c) => c[2])).toEqual([undefined, 'c1', 'c2'])
    expect(await names()).toEqual(['Two', 'Uno'])
  })

  it('drops the pulled records on reset, but not what was saved otherwise', async () => {
    await putRecord('draft', 'd', { note: 'mine' })
    await pull(page({ changes: [patient(1, 'One')] }))
    await pull(page({ reset: true, changes: [patient(2, 'Two')] }))
    expect(await names()).toEqual(['Two'])
    expect(await getRecord('draft', 'd')).toEqual({ note: 'mine' })
  })

  it('drops records that left the window', async () => {
    await pull(page({ changes: [patient(1, 'Old', '2026-02-01T00:00:00Z'), patient(2, 'New')] }))
    await pull(page({ window: { historyMonths: 6, from: '2026-06-01T00:00:00Z' } }))
    expect(await names()).toEqual(['New'])
  })

  it('keeps one copy and cursor per user', async () => {
    await pull(page({ changes: [patient(1, 'One')] }))
    closeVault()
    await openVault(B, 'pw')
    signedIn = 'u2'
    await pull(page({ cursor: 'b1' }))
    expect(fetchPage).toHaveBeenLastCalledWith('u2', 'REC1', undefined)
    expect(await names()).toEqual([])
  })

  it('waits until the signed-in user’s entries have uploaded', async () => {
    const entry = await register()
    await puller.run()
    expect(fetchPage).not.toHaveBeenCalled()

    await settleEntry(entry.seq, { status: 'UPLOADED' })
    await puller.run()
    expect(fetchPage).toHaveBeenCalledTimes(1)
  })

  it('does not wait for entries handed over for approval: their records are gone', async () => {
    const entry = await register()
    await noteEntry(entry.seq, { handOver: true })
    await puller.run()
    expect(fetchPage).toHaveBeenCalledTimes(1)
  })

  it('applies nothing when something was saved while the page was on its way', async () => {
    fetchPage.mockImplementationOnce(async () => {
      await register()
      return page({ changes: [patient(1, 'One')] })
    })
    await puller.run()
    expect(await names()).toEqual([])
  })

  it('applies nothing for a user who is no longer the one open', async () => {
    fetchPage.mockImplementationOnce(async () => {
      closeVault()
      await openVault(B, 'pw')
      return page({ changes: [patient(1, 'One')] })
    })
    await puller.run()
    expect(await names()).toEqual([])
  })

  it('lets only one pull run at a time, also from another tab', async () => {
    let answer!: (value: PullPage) => void
    fetchPage.mockImplementationOnce(() => new Promise((resolve) => (answer = resolve)))
    const otherTab = createPuller({ fetch: fetchPage, session: () => 'u1', online: () => true })
    const first = puller.run()
    await vi.waitFor(() => expect(fetchPage).toHaveBeenCalledTimes(1))
    const second = otherTab.run()
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(fetchPage).toHaveBeenCalledTimes(1)
    answer(page({ cursor: 'c1' }))
    await Promise.all([first, second])
    expect(fetchPage).toHaveBeenLastCalledWith('u1', 'REC1', 'c1')
  })

  it('does nothing offline or without a server session', async () => {
    online = false
    await puller.run()
    online = true
    signedIn = null
    await puller.run()
    expect(fetchPage).not.toHaveBeenCalled()
  })

  it('keeps the pages it has when a later one fails, and carries on from there', async () => {
    fetchPage
      .mockResolvedValueOnce(page({ cursor: 'c1', hasMore: true, changes: [patient(1, 'One')] }))
      .mockRejectedValueOnce(new Error('no answer'))
    await puller.run()
    await pull(page({ cursor: 'c2' }))
    expect(fetchPage).toHaveBeenLastCalledWith('u1', 'REC1', 'c1')
    expect(await names()).toEqual(['One'])
  })
})

import { DOMWrapper, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, NETWORK_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { loadDevice, saveDevice } from '../../core/offline/device'
import { applyPulled } from '../../core/offline/localStore'
import { refreshLocalStatus } from '../../core/offline/localStatus'
import { addEntry, listEntries, readEntry, settleEntry } from '../../core/offline/outbox'
import { closeVault, openVault } from '../../core/offline/vault'
import { testUser } from '../../test/mountApp'
import { resetOfflineStore } from '../../test/offline'
import { REFRESH_MS } from '../queue/types'
import type { BedBoard, BedState, BoardBed } from './api'
import BedBoardPage from './BedBoardPage.vue'

vi.mock('../../core/offline/uploadService', () => ({ kickUpload: vi.fn() }))

const en = messages.en
const bed = (id: number, state: BedState, over: Partial<BoardBed> = {}): BoardBed => ({
  id,
  roomNo: String(id),
  airConditioned: true,
  bedNo: '1',
  state,
  reason: null,
  mark: `mark-${id}`,
  patient: null,
  ...over,
})
const board = (over: Partial<BedBoard> = {}): BedBoard => ({
  patients: true,
  canChange: true,
  asOf: '2027-01-04T04:00:00Z',
  wards: [
    {
      code: 'PAY',
      name: 'Test paying ward',
      wardType: 'PAYING',
      sexCode: null,
      beds: [
        bed(1, 'OCCUPIED', {
          patient: { pid: 'TEST-1', name: 'Test Patient', day: 3, days: 14 },
        }),
        bed(2, 'FREE'),
      ],
    },
    {
      code: 'SHARED',
      name: 'Test shared ward',
      wardType: 'NON_PAYING',
      sexCode: 'FEMALE',
      beds: [
        bed(3, 'CLEANING', { roomNo: 'Hall', bedNo: 'K1' }),
        bed(4, 'BLOCKED', { roomNo: 'Hall', bedNo: 'K2', reason: 'Broken' }),
      ],
    },
  ],
  ...over,
})
const noAnswer = () => new ApiRequestError(0, NETWORK_ERROR)
const api = { board: vi.fn(), changeState: vi.fn() }
const body = () => new DOMWrapper(document.body)
const find = (test: string) => body().find(`[data-test="${test}"]`)
let wrapper: VueWrapper | undefined

/** The local database answers on later turns of the event loop. */
async function settle() {
  for (let i = 0; i < 6; i++) {
    await new Promise((resolve) => setTimeout(resolve, 10))
    await flushPromises()
  }
}
async function open() {
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().apply({
    accessToken: 'test-access',
    refreshToken: 'test-refresh',
    user: testUser({ permissions: ['bed.allocate'] }),
  })
  wrapper = mount(BedBoardPage, {
    props: { api, refApi: { getList: vi.fn().mockRejectedValue(noAnswer()) } } as never,
    global: { plugins: [pinia, createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await settle()
}
async function connect(online: boolean) {
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(online)
  window.dispatchEvent(new Event(online ? 'online' : 'offline'))
  await settle()
}
async function change(id: number, to: BedState, reason?: string) {
  await find(`change-${id}`).trigger('click')
  await flushPromises()
  await find(`to-${to}`).find('input').setValue(true)
  if (reason) await find('reason').find('input').setValue(reason)
  await find('bed-form').trigger('submit')
  await settle()
}
const saved = async () =>
  Promise.all(
    (await listEntries()).map(async (row) => {
      const entry = await readEntry(row)
      return [entry.type, JSON.parse(entry.payload!)]
    }),
  )
/** This computer, with the board as it last received it. */
async function computer(department: string, wardMain: boolean) {
  await saveDevice({ shortName: 'W1', department, wardMain }, 'c')
  await openVault({ id: testUser().id, username: testUser().username }, 'pw')
  await applyPulled({
    reset: false,
    dropBefore: null,
    records: [{ entity: 'snapshot', id: 'bedBoard', value: board() }],
  })
}

describe('bed board', () => {
  beforeEach(async () => {
    closeVault()
    await resetOfflineStore()
    await loadDevice()
    api.board.mockReset().mockResolvedValue(board())
    api.changeState.mockReset().mockResolvedValue(undefined)
    await connect(true)
  })
  afterEach(() => {
    wrapper?.unmount()
    wrapper = undefined
    closeVault()
    vi.useRealTimers()
    vi.restoreAllMocks()
    document.body.innerHTML = ''
  })

  it('shows each bed in words, the patient with the day, and the figures', async () => {
    await open()
    expect(find('bed-1').text()).toContain(en.beds.state.OCCUPIED)
    expect(find('bed-1').text()).toContain('Test Patient (TEST-1)')
    expect(find('bed-1').text()).toContain('Day 3 of 14')
    expect(find('bed-4').text()).toContain('Broken')
    expect(find('figure-occupied').text()).toContain('25%')
    expect(find('figure-freePaying').text()).toContain('1')
    expect(find('figure-freeNonPaying').text()).toContain('0')
    expect(find('figure-cleaning').text()).toContain('1')
    // An occupied bed is changed by a discharge or transfer only.
    expect(find('change-1').exists()).toBe(false)
    expect(find('offline').exists()).toBe(false)
  })

  it('changes a bed on the server and shows the board again', async () => {
    await open()
    await change(2, 'RESERVED', 'Arrives tomorrow')
    expect(api.changeState).toHaveBeenCalledWith(2, {
      from: 'FREE',
      to: 'RESERVED',
      reason: 'Arrives tomorrow',
      seen: 'mark-2',
      mark: expect.any(String),
    })
    await change(3, 'FREE')
    expect(api.changeState).toHaveBeenLastCalledWith(3, {
      from: 'CLEANING',
      to: 'FREE',
      reason: null,
      seen: 'mark-3',
      mark: expect.any(String),
    })
    expect(api.board).toHaveBeenCalledTimes(3)
    expect(await listEntries()).toHaveLength(0)
  })

  it('says when someone else changed the bed first', async () => {
    api.changeState.mockRejectedValue(
      new ApiRequestError(409, { code: 'X', messageKey: 'x', fieldErrors: [], traceId: 't' }),
    )
    await open()
    await change(3, 'FREE')
    expect(find('bed-error').text()).toBe(en.beds.changed)
    // A second try is the same change, and closing shows what is there now.
    await find('bed-form').trigger('submit')
    await settle()
    const [first, second] = api.changeState.mock.calls.map((call) => call[1].mark)
    expect(second).toBe(first)
    api.board.mockClear()
    await find('close').trigger('click')
    await settle()
    expect(api.board).toHaveBeenCalled()
  })

  it('asks again every few seconds, but not while locked', async () => {
    await open()
    wrapper!.unmount()
    vi.useFakeTimers()
    api.board.mockClear()
    const pinia = createPinia()
    setActivePinia(pinia)
    const auth = useAuthStore()
    wrapper = mount(BedBoardPage, {
      props: { api, refApi: { getList: vi.fn().mockRejectedValue(noAnswer()) } } as never,
      global: { plugins: [pinia, createAppVuetify(), createAppI18n('en')] },
    })
    await vi.advanceTimersByTimeAsync(REFRESH_MS)
    const asked = api.board.mock.calls.length
    expect(asked).toBeGreaterThanOrEqual(2)
    auth.locked = true
    await vi.advanceTimersByTimeAsync(REFRESH_MS * 3)
    expect(api.board).toHaveBeenCalledTimes(asked)
  })

  it('shows no change button to who may only see free beds', async () => {
    api.board.mockResolvedValue(board({ patients: false, canChange: false }))
    await open()
    expect(body().findAll('[data-test^="change-"]')).toHaveLength(0)
  })

  it('without a connection, another computer shows the last board and changes nothing', async () => {
    await computer('PAY', false)
    await connect(false)
    await open()
    expect(api.board).not.toHaveBeenCalled()
    expect(find('offline').text()).toContain(en.beds.offline)
    expect(find('as-of').text()).toContain('2027')
    expect(find('bed-1').text()).toContain('Test Patient')
    expect(body().findAll('[data-test^="change-"]')).toHaveLength(0)
  })

  it('without a connection, the main computer of a ward changes that ward only', async () => {
    await computer(' pay ', true)
    await connect(false)
    await open()
    expect(find('offline').text()).toContain(en.beds.offlineMain)
    expect(find('change-3').exists()).toBe(false)
    await change(2, 'BLOCKED', 'Broken')
    expect(find('bed-2').text()).toContain(en.beds.state.BLOCKED)
    expect(find('bed-2').text()).toContain(en.mySessions.waiting)
    await change(2, 'FREE', 'Repaired')
    expect(find('bed-2').text()).toContain(en.beds.state.FREE)
    const changes = await saved()
    expect(changes).toMatchObject([
      [
        'ipd.bed-state',
        { bedId: 2, from: 'FREE', to: 'BLOCKED', reason: 'Broken', seen: 'mark-2' },
      ],
      ['ipd.bed-state', { bedId: 2, from: 'BLOCKED', to: 'FREE', reason: 'Repaired' }],
    ])
    // The second change is built on the first, so the server refuses both or neither.
    expect(changes[1]![1].seen).toBe(changes[0]![1].mark)
    expect(api.changeState).not.toHaveBeenCalled()
  })

  it('the main computer saves its own ward here while connected too, and other wards directly', async () => {
    await computer('PAY', true)
    await open()
    await change(2, 'RESERVED', 'Test')
    expect(api.changeState).not.toHaveBeenCalled()
    expect(find('bed-2').text()).toContain(en.beds.state.RESERVED)
    await change(3, 'FREE')
    expect(api.changeState).toHaveBeenCalledTimes(1)
    expect(await listEntries()).toHaveLength(1)
    await settleEntry(1, { status: 'UPLOADED' })
    await connect(false)
    await connect(true)
    expect(find('bed-waiting').exists()).toBe(false)
  })

  it('warns and blocks other wards when the server does not answer', async () => {
    await computer('PAY', true)
    api.board.mockRejectedValue(noAnswer())
    await open()
    expect(find('offline').text()).toContain(en.beds.offlineMain)
    expect(find('change-2').exists()).toBe(true)
    expect(find('change-3').exists()).toBe(false)
  })

  it('warns and changes nothing when the server stops answering a computer without a store', async () => {
    await open()
    expect(find('change-3').exists()).toBe(true)
    api.changeState.mockRejectedValue(noAnswer())
    api.board.mockRejectedValue(noAnswer())
    await change(3, 'FREE')
    await find('close').trigger('click')
    await settle()
    expect(find('offline').text()).toContain(en.beds.offline)
    expect(find('bed-1').text()).toContain('Test Patient')
    expect(body().findAll('[data-test^="change-"]')).toHaveLength(0)
  })

  it('keeps the board it last showed, not an older one', async () => {
    await computer('PAY', false)
    const newer = board({ asOf: '2028-02-02T04:00:00Z' })
    newer.wards[0]!.beds[1]!.state = 'RESERVED'
    api.board.mockResolvedValue(newer)
    await open()
    await connect(false)
    expect(find('bed-2').text()).toContain(en.beds.state.RESERVED)
    expect(find('as-of').text()).toContain('2028')
  })

  it("warns while another user's changes wait on this computer", async () => {
    await computer('PAY', true)
    await open()
    expect(find('others-waiting').exists()).toBe(false)
    wrapper!.unmount()
    closeVault()
    await openVault({ id: 'other', username: 'other' }, 'pw')
    await addEntry({ entity: 'bed', type: 'ipd.bed-state', payload: {} })
    closeVault()
    await openVault({ id: testUser().id, username: testUser().username }, 'pw')
    await open()
    expect(find('others-waiting').text()).toBe(en.beds.othersWaiting)
  })

  it('says why a change cannot be saved now', async () => {
    await open()
    await find('change-3').trigger('click')
    await flushPromises()
    await connect(false)
    await find('bed-form').trigger('submit')
    await settle()
    expect(find('bed-error').text()).toBe(en.offline.blocked.WARD_MAIN_ONLY)
    expect(api.changeState).not.toHaveBeenCalled()
  })

  it('says so when the board was never received', async () => {
    await connect(false)
    await open()
    expect(find('error').text()).toBe(en.beds.notStored)
  })

  /** A change made here that the server has since refused. */
  async function refused(bedId: number, code: string) {
    const entry = await addEntry({
      entity: 'bed',
      type: 'ipd.bed-state',
      payload: { bedId, from: 'FREE', to: 'RESERVED', reason: 'For tomorrow' },
    })
    await settleEntry(entry.seq, { status: 'REJECTED', code })
    await refreshLocalStatus()
    await settle()
  }

  it('tells who made a change that the server refused it, until they have seen it', async () => {
    await computer('PAY', true)
    await open()
    expect(find('refused').exists()).toBe(false)
    await refused(2, 'BED_CHANGED')
    const notice = find('refused').text()
    expect(notice).toContain('Test paying ward')
    expect(notice).toContain('Room 2')
    expect(notice).toContain(en.beds.action.RESERVED)
    expect(notice).toContain('For tomorrow')
    expect(notice).toContain(en.refused.why.BED_CHANGED)

    await find('refused-seen').trigger('click')
    await settle()
    expect(find('refused').exists()).toBe(false)
    wrapper!.unmount()
    await open()
    expect(find('refused').exists()).toBe(false)
    expect((await listEntries())[0]!.status).toBe('REJECTED')
  })

  it("shows nobody else's refused change, and words an unknown bed and reason", async () => {
    await computer('PAY', true)
    await refused(99, 'SOMETHING_NEW')
    await open()
    expect(find('refused').text()).toContain(en.beds.unknownBed)
    expect(find('refused').text()).toContain('SOMETHING_NEW')
    wrapper!.unmount()
    closeVault()
    await openVault({ id: '2', username: 'other' }, 'pw2')
    await open()
    expect(find('refused').exists()).toBe(false)
  })
})

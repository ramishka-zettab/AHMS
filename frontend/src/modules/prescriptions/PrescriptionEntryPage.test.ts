import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory } from 'vue-router'
import { createAppRouter } from '../../app/router'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { saveDevice } from '../../core/offline/device'
import { applyPulled } from '../../core/offline/localStore'
import { listEntries, noteEntry, readEntry, settleEntry } from '../../core/offline/outbox'
import { refreshLocalStatus } from '../../core/offline/localStatus'
import { uploadState } from '../../core/offline/uploader'
import { kickUpload } from '../../core/offline/uploadService'
import { closeVault, openVault } from '../../core/offline/vault'
import { testUser } from '../../test/mountApp'
import { resetOfflineStore } from '../../test/offline'
import PrescriptionEntryPage from './PrescriptionEntryPage.vue'

vi.mock('../../core/offline/uploadService', () => ({ kickUpload: vi.fn() }))

// 00:30 on 30 December in the hospital, still the 29th in UTC.
const NOW = new Date('2026-12-29T19:00:00Z')
const today = '2026-12-30'
const m = messages.en.prescriptions

const entryData = {
  date: today,
  visits: [
    {
      visitId: 11,
      visitNo: 'V11',
      tokenNo: '4',
      pid: 'PID-A',
      patientName: 'Sample A',
      doctorId: 5,
    },
    {
      visitId: 12,
      visitNo: 'V12',
      tokenNo: '7',
      pid: 'PID-B',
      patientName: 'Sample B',
      doctorId: 6,
    },
  ],
  doctors: [
    { doctorId: 5, name: 'Doctor Five', title: null },
    { doctorId: 6, name: 'Doctor Six', title: null },
  ],
  medicines: [
    {
      itemId: 1,
      code: 'M1',
      nameEn: 'Medicine One',
      nameSi: null,
      nameTa: null,
      unit: 'ML',
      externalOnly: false,
    },
    {
      itemId: 2,
      code: 'M2',
      nameEn: 'Medicine Two',
      nameSi: null,
      nameTa: null,
      unit: 'G',
      externalOnly: true,
    },
  ],
  paperNos: ['P-000050'],
}
const queuedRow = {
  id: 9,
  rxNo: 'RX-000009',
  tempNo: null,
  hasPhoto: false,
  paperNo: 'P-000009',
  pid: 'PID-A',
  patientName: 'Sample A',
  doctorId: 5,
  doctorName: 'Doctor Five',
  eventAt: '2026-12-29T18:00:00Z',
}

const api = {
  entryData: vi.fn(),
  lookup: vi.fn(),
  enter: vi.fn(),
  queue: vi.fn(),
  enteredInError: vi.fn(),
  addPhoto: vi.fn(),
  photoLink: vi.fn(),
}
const referenceApi = { getList: vi.fn() }
const answer = (status: number, extra: object = {}) =>
  new ApiRequestError(status, { ...UNKNOWN_ERROR, ...extra })

function setOnline(value: boolean) {
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(value)
  window.dispatchEvent(new Event(value ? 'online' : 'offline'))
}

/** The local database answers on later turns of the event loop. */
async function settle() {
  for (let i = 0; i < 5; i++) {
    await new Promise((resolve) => setTimeout(resolve, 10))
    await flushPromises()
  }
}

const ALL = ['prescription.enter', 'prescription.verify', 'pharmacy.dispense']

async function open(permissions = ALL) {
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().apply({
    accessToken: 'test-access',
    refreshToken: 'test-refresh',
    user: testUser({ permissions }),
  })
  const wrapper = mount(PrescriptionEntryPage, {
    props: { api, referenceApi } as never,
    global: {
      plugins: [
        pinia,
        createAppVuetify(),
        createAppI18n('en'),
        createAppRouter(createMemoryHistory()),
      ],
    },
    attachTo: document.body,
  })
  await settle()
  return wrapper
}

type Page = Awaited<ReturnType<typeof open>>

async function select(wrapper: Page, test: string, value: unknown) {
  const field = [
    ...wrapper.findAllComponents({ name: 'VSelect' }),
    ...wrapper.findAllComponents({ name: 'VAutocomplete' }),
  ].find((c) => c.attributes('data-test') === test)!
  field.vm.$emit('update:modelValue', value)
  await settle()
}
const type = async (wrapper: Page, test: string, value: string) => {
  await wrapper.find(`[data-test="${test}"] input`).setValue(value)
}
const press = async (wrapper: Page, test: string) => {
  await wrapper.find(`[data-test="${test}"]`).trigger('click')
  await settle()
}
const check = async (wrapper: Page, test: string, on = true) => {
  await wrapper.find(`[data-test="${test}"] input`).setValue(on)
  await settle()
}
const saveButton = (wrapper: Page) => wrapper.find('[data-test="save"]')
const disabled = (wrapper: Page) => saveButton(wrapper).attributes('disabled') !== undefined
const isChecked = (wrapper: Page) =>
  (wrapper.find('[data-test="checked"] input').element as HTMLInputElement).checked

async function fillLine(wrapper: Page, at = 0, itemId = 1) {
  await select(wrapper, `medicine-${at}`, itemId)
  await type(wrapper, `dose-${at}`, '10 ml')
  await type(wrapper, `days-${at}`, '5')
  await type(wrapper, `qty-${at}`, '100')
}

async function fill(wrapper: Page, paper = '123') {
  await select(wrapper, 'visit', 11)
  if (paper) await type(wrapper, 'paper', paper)
  else await check(wrapper, 'no-paper')
  await fillLine(wrapper)
  await check(wrapper, 'checked')
}

async function submit(wrapper: Page) {
  await wrapper.find('[data-test="entry-form"]').trigger('submit')
  await settle()
}

const queued = async () =>
  Promise.all(
    (await listEntries()).map(async (row) => {
      const entry = await readEntry(row)
      return { type: entry.type, payload: JSON.parse(entry.payload!) }
    }),
  )

async function store() {
  await applyPulled({
    reset: false,
    dropBefore: null,
    records: [
      { entity: 'snapshot', id: 'prescriptionEntry', value: entryData },
      {
        entity: 'patient',
        id: '3',
        value: { id: 3, pid: 'PID-C', firstName: 'Stored', lastName: 'Person' },
      },
    ],
  })
}

describe('prescription entry', () => {
  beforeEach(async () => {
    closeVault()
    await resetOfflineStore()
    // Only the clock is faked: the local database runs on the real timers.
    vi.useFakeTimers({ toFake: ['Date'], now: NOW })
    await saveDevice({ shortName: 'REC1', department: 'Pharmacy', wardMain: false }, 'c')
    await openVault({ id: testUser().id, username: testUser().username }, 'pw')
    await store()
    api.entryData.mockResolvedValue(entryData)
    api.queue.mockResolvedValue({ items: [queuedRow], page: 0, totalPages: 1 })
    api.enter.mockResolvedValue({ id: 1, rxNo: 'RX-000001', paperNo: 'P-000123' })
    api.enteredInError.mockResolvedValue(undefined)
    referenceApi.getList.mockResolvedValue({ items: [] })
    setOnline(true)
    // jsdom has no scrolling.
    vi.spyOn(window, 'scrollTo').mockImplementation(() => {})
    Element.prototype.scrollIntoView = vi.fn()
    uploadState.lastUploadAt = null
    uploadState.status = 'idle'
  })
  afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
    for (const call of Object.values(api)) call.mockReset()
    vi.mocked(kickUpload).mockClear()
    document.body.innerHTML = ''
  })

  it('saves a checked paper prescription for a patient seen today', async () => {
    const wrapper = await open()
    expect(kickUpload).toHaveBeenCalledTimes(1)
    expect(disabled(wrapper)).toBe(true)

    await fill(wrapper)
    expect(disabled(wrapper)).toBe(false)
    await submit(wrapper)

    expect(api.enter).toHaveBeenCalledWith({
      entryKey: expect.stringMatching(/^[0-9a-f-]{36}$/),
      visitId: 11,
      doctorId: 5,
      paperNo: 'P-000123',
      noPaperNumber: false,
      checked: true,
      lines: [{ itemId: 1, dose: '10 ml', frequencyCode: null, whenCode: null, days: 5, qty: 100 }],
    })
    const done = wrapper.find('[data-test="done"]').text()
    expect(done).toContain('RX-000001')
    expect(done).toContain('P-000123')
    expect(wrapper.find('[data-test="write-number"]').exists()).toBe(false)
    expect(kickUpload).toHaveBeenCalledTimes(2)
    expect(await queued()).toHaveLength(0)
  })

  it('shows the top of the page after saving and when starting the next one', async () => {
    const scroll = vi.spyOn(window, 'scrollTo').mockImplementation(() => {})
    const wrapper = await open()
    await fill(wrapper)

    await submit(wrapper)
    expect(scroll).toHaveBeenLastCalledWith({ top: 0 })
    scroll.mockClear()
    await press(wrapper, 'next')
    expect(scroll).toHaveBeenLastCalledWith({ top: 0 })
  })

  it('tells the pharmacist to write the system number when the paper has none', async () => {
    api.enter.mockResolvedValue({ id: 1, rxNo: 'RX-000002', paperNo: null })
    const wrapper = await open()

    await fill(wrapper, '')
    await submit(wrapper)

    expect(api.enter.mock.calls[0]![0]).toMatchObject({ paperNo: null, noPaperNumber: true })
    expect(wrapper.find('[data-test="write-number"]').text()).toBe(
      m.writeNumber.replace('{number}', 'RX-000002'),
    )
  })

  it('clears the check when a line is edited, added or removed', async () => {
    const wrapper = await open()
    await fill(wrapper)
    expect(isChecked(wrapper)).toBe(true)

    await type(wrapper, 'dose-0', '5 ml')
    await settle()
    expect(isChecked(wrapper)).toBe(false)
    expect(disabled(wrapper)).toBe(true)

    await check(wrapper, 'checked')
    await press(wrapper, 'add-line')
    expect(isChecked(wrapper)).toBe(false)

    await fillLine(wrapper, 1, 2)
    await check(wrapper, 'checked')
    await press(wrapper, 'remove-1')
    expect(isChecked(wrapper)).toBe(false)
  })

  it('clears the check when the patient or the paper number changes', async () => {
    const wrapper = await open()
    await fill(wrapper)

    await type(wrapper, 'paper', '124')
    await settle()
    expect(isChecked(wrapper)).toBe(false)

    await check(wrapper, 'checked')
    await check(wrapper, 'no-paper')
    expect(isChecked(wrapper)).toBe(false)

    await check(wrapper, 'checked')
    await press(wrapper, 'change')
    expect(isChecked(wrapper)).toBe(false)

    await check(wrapper, 'checked')
    await select(wrapper, 'visit', 12)
    expect(isChecked(wrapper)).toBe(false)
  })

  const lateAnswer = {
    pid: 'PID-Z',
    patientName: 'Sample Z',
    visits: [{ visitId: 30, visitNo: 'V30', date: '2026-12-20', doctorId: 6 }],
  }

  it('drops a patient search that answers after another patient was chosen', async () => {
    let answerLookup!: (value: unknown) => void
    api.lookup.mockReturnValue(new Promise((resolve) => (answerLookup = resolve)))
    const wrapper = await open()
    await type(wrapper, 'pid', 'PID-Z')
    await press(wrapper, 'find-pid')

    await fill(wrapper)
    answerLookup(lateAnswer)
    await settle()

    expect(wrapper.find('[data-test="chosen"]').text()).toContain('Sample A')
    expect(isChecked(wrapper)).toBe(true)
    await submit(wrapper)
    expect(api.enter.mock.calls[0]![0]).toMatchObject({ visitId: 11, doctorId: 5 })
    expect(wrapper.find('[data-test="done"]').text()).toContain('Sample A (PID-A)')
  })

  it('drops the late error of a search that was overtaken', async () => {
    let fail!: (error: unknown) => void
    api.lookup.mockReturnValue(new Promise((_, reject) => (fail = reject)))
    const wrapper = await open()
    await type(wrapper, 'pid', 'PID-Z')
    await press(wrapper, 'find-pid')

    await select(wrapper, 'visit', 11)
    fail(answer(404))
    await settle()

    expect(wrapper.find('[data-test="error"]').exists()).toBe(false)
  })

  it('takes the answer of the newest patient search only', async () => {
    let answerFirst!: (value: unknown) => void
    api.lookup
      .mockReturnValueOnce(new Promise((resolve) => (answerFirst = resolve)))
      .mockResolvedValueOnce({ ...lateAnswer, pid: 'PID-Y', patientName: 'Sample Y' })
    const wrapper = await open()
    await type(wrapper, 'pid', 'PID-Z')
    // Submitted directly twice: the form stays until a patient is chosen.
    const search = wrapper.find('[data-test="pid"]').element.closest('form')!
    search.dispatchEvent(new Event('submit'))
    await type(wrapper, 'pid', 'PID-Y')
    search.dispatchEvent(new Event('submit'))
    await settle()
    answerFirst(lateAnswer)
    await settle()

    expect(wrapper.find('[data-test="chosen"]').text()).toContain('Sample Y')
  })

  it.each([
    ['dose-0', ' '],
    ['days-0', ''],
    ['days-0', '2.5'],
    ['qty-0', '0'],
    ['qty-0', '1.0005'],
    ['paper', '12'],
  ])('does not save with %s typed as %j', async (field, value) => {
    const wrapper = await open()
    await fill(wrapper)

    await type(wrapper, field, value)
    await settle()
    await check(wrapper, 'checked')

    expect(disabled(wrapper)).toBe(true)
    await submit(wrapper)
    expect(api.enter).not.toHaveBeenCalled()
  })

  it('does not let someone without the check permission save', async () => {
    const wrapper = await open(['prescription.enter'])
    await fill(wrapper)

    expect(disabled(wrapper)).toBe(true)
    expect(wrapper.text()).toContain(m.noVerify)
    expect(wrapper.find('[data-test="ready"]').exists()).toBe(false)
  })

  it('marks a line that is for external use', async () => {
    const wrapper = await open()
    expect(wrapper.find('[data-test="external-0"]').exists()).toBe(false)

    await select(wrapper, 'medicine-0', 2)
    expect(wrapper.find('[data-test="external-0"]').text()).toBe(m.external)

    await select(wrapper, 'medicine-0', 1)
    await select(wrapper, 'when-0', 'EXTERNAL_ONLY')
    expect(wrapper.find('[data-test="external-0"]').exists()).toBe(true)
  })

  it('shows a used paper number under its field', async () => {
    api.enter.mockRejectedValue(
      answer(400, {
        fieldErrors: [{ field: 'paperNo', messageKey: 'validation.duplicatePaperNo' }],
      }),
    )
    const wrapper = await open()
    await fill(wrapper)
    await submit(wrapper)

    expect(wrapper.find('[data-test="paper"]').text()).toContain(
      messages.en.validation.duplicatePaperNo,
    )
    expect(wrapper.find('[data-test="done"]').exists()).toBe(false)
    expect(await queued()).toHaveLength(0)
  })

  it('takes the pharmacist to the paper number when the server refuses it', async () => {
    api.enter.mockRejectedValue(
      answer(400, {
        fieldErrors: [{ field: 'paperNo', messageKey: 'validation.duplicatePaperNo' }],
      }),
    )
    const wrapper = await open()
    await fill(wrapper)

    await submit(wrapper)

    const input = wrapper.find('[data-test="paper"] input').element
    expect(document.activeElement).toBe(input)
    const scrolled = vi.mocked(Element.prototype.scrollIntoView).mock.contexts as Element[]
    expect(scrolled.some((element) => element.contains(input))).toBe(true)
  })

  it('takes the pharmacist to the message when the save is refused', async () => {
    api.enter.mockRejectedValue(answer(400))
    const wrapper = await open()
    await fill(wrapper)
    vi.mocked(window.scrollTo).mockClear()

    await submit(wrapper)

    expect(wrapper.find('[data-test="error"]').text()).toContain(m.refused)
    expect(window.scrollTo).toHaveBeenLastCalledWith({ top: 0 })
  })

  async function uploaded(seq: number) {
    await settleEntry(seq, { status: 'UPLOADED' })
    uploadState.lastUploadAt = new Date().toISOString()
    await settle()
  }

  it('reads the ready list again and drops "will be sent" once the queued entry is sent', async () => {
    api.enter.mockRejectedValue(answer(503))
    api.queue.mockRejectedValue(answer(503))
    const wrapper = await open()
    await fill(wrapper)
    await submit(wrapper)
    expect(wrapper.find('[data-test="queued"]').exists()).toBe(true)

    // Something else was uploaded: this entry still waits.
    uploadState.lastUploadAt = '2026-12-29T18:59:00Z'
    await settle()
    expect(wrapper.find('[data-test="queued"]').exists()).toBe(true)

    api.queue.mockResolvedValue({ items: [queuedRow], page: 0, totalPages: 1 })
    const [row] = await listEntries()
    await uploaded(row!.seq)

    expect(wrapper.find('[data-test="queued"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="ready"]').text()).toContain('RX-000009')
    expect(wrapper.find('[data-test="ready"]').text()).not.toContain(messages.en.error.unknown)
  })

  /** A prescription saved here, and the number it waits under. */
  async function queue(paper?: string) {
    api.enter.mockRejectedValue(answer(503))
    const wrapper = await open()
    await fill(wrapper, paper)
    await submit(wrapper)
    const [row] = await listEntries()
    return { wrapper, seq: row!.seq, card: () => wrapper.find('[data-test="done"]').text() }
  }

  /** What the app shell does after a run of the uploader. */
  async function statusRead() {
    await refreshLocalStatus()
    await settle()
  }

  it('says the server refused a queued prescription whose paper number was used meanwhile', async () => {
    const { wrapper, seq, card } = await queue()

    await settleEntry(seq, { status: 'REJECTED', code: 'PAPER_NUMBER_USED' })
    await statusRead()

    const refused = wrapper.find('[data-test="refused"]').text()
    expect(refused).toContain('The server refused this prescription')
    expect(refused).toContain(messages.en.validation.duplicatePaperNo)
    expect(refused).toContain('Check the Sync screen')
    expect(wrapper.find('[data-test="queued"]').exists()).toBe(false)
    expect(card()).not.toContain(m.saved)
    expect(card()).toContain('P-000123')
    expect(card()).toContain('RX-REC1-0001')
  })

  it('says a queued prescription was refused on review', async () => {
    const { wrapper, seq } = await queue()

    await settleEntry(seq, { status: 'REJECTED', code: 'REFUSED_BY_REVIEW' })
    await statusRead()

    expect(wrapper.find('[data-test="refused"]').text()).toContain(
      messages.en.syncStatus.changeState.REFUSED_BY_REVIEW,
    )
  })

  it('does not ask for a refused number to be written on the paper', async () => {
    const { wrapper, seq, card } = await queue('')

    await settleEntry(seq, { status: 'REJECTED', code: 'VISIT_NOT_FOUND' })
    await statusRead()

    expect(wrapper.find('[data-test="refused"]').text()).toContain('Refused: VISIT_NOT_FOUND')
    expect(wrapper.find('[data-test="write-number"]').exists()).toBe(false)
    expect(card()).toContain('RX-REC1-0001')
  })

  it('says a held prescription waits for approval', async () => {
    const { wrapper, seq } = await queue()

    await noteEntry(seq, { held: true })
    await statusRead()

    expect(wrapper.find('[data-test="held"]').text()).toContain('Sent for approval')
    expect(wrapper.find('[data-test="queued"]').exists()).toBe(false)
  })

  it('says when uploading has stopped under a queued prescription', async () => {
    const { wrapper } = await queue()
    expect(wrapper.find('[data-test="attention"]').exists()).toBe(false)

    uploadState.status = 'attention'
    await settle()

    expect(wrapper.find('[data-test="attention"]').text()).toContain(
      messages.en.syncStatus.needsAttention,
    )
  })

  it('finds a patient by their exact number and takes the visit and doctor', async () => {
    api.lookup.mockResolvedValue({
      pid: 'PID-Z',
      patientName: 'Sample Z',
      visits: [{ visitId: 30, visitNo: 'V30', date: '2026-12-20', doctorId: 6 }],
    })
    const wrapper = await open()

    await type(wrapper, 'pid', ' pid-z ')
    await press(wrapper, 'find-pid')

    expect(api.lookup).toHaveBeenCalledWith('PID-Z')
    expect(wrapper.find('[data-test="chosen"]').text()).toContain('Sample Z')
    await type(wrapper, 'paper', '124')
    await fillLine(wrapper)
    await check(wrapper, 'checked')
    await submit(wrapper)
    expect(api.enter.mock.calls[0]![0]).toMatchObject({ visitId: 30, doctorId: 6 })
  })

  it('says when no patient has the number', async () => {
    api.lookup.mockRejectedValue(answer(404))
    const wrapper = await open()

    await type(wrapper, 'pid', 'PID-NONE')
    await press(wrapper, 'find-pid')

    expect(wrapper.find('[data-test="error"]').text()).toContain(m.patientNotFound)
    expect(wrapper.find('[data-test="chosen"]').exists()).toBe(false)
  })

  it('saves on this computer without a connection, with its own number', async () => {
    setOnline(false)
    const wrapper = await open()
    expect(wrapper.find('[data-test="offline"]').text()).toContain(m.offlineQueue)

    await fill(wrapper, '')
    await submit(wrapper)

    expect(await queued()).toEqual([
      {
        type: 'pharmacy.prescription',
        payload: {
          entryKey: expect.any(String),
          tempNumber: 'RX-REC1-0001',
          visitId: 11,
          pid: 'PID-A',
          doctorId: 5,
          paperNo: null,
          noPaperNumber: true,
          checked: true,
          lines: [
            { itemId: 1, dose: '10 ml', frequencyCode: null, whenCode: null, days: 5, qty: 100 },
          ],
        },
      },
    ])
    expect(api.enter).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="queued"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="write-number"]').text()).toContain('RX-REC1-0001')
  })

  it('takes a typed number without a connection, leaving the visit for the server', async () => {
    setOnline(false)
    const wrapper = await open()

    await type(wrapper, 'pid', 'PID-C')
    await press(wrapper, 'find-pid')
    expect(wrapper.find('[data-test="chosen"]').text()).toContain('Stored Person')
    await select(wrapper, 'doctor', 6)
    await type(wrapper, 'paper', '124')
    await fillLine(wrapper)
    await check(wrapper, 'checked')
    await submit(wrapper)

    expect((await queued())[0]!.payload).toMatchObject({ visitId: null, pid: 'PID-C', doctorId: 6 })
  })

  it('blocks a paper number this computer already knows of, without a connection', async () => {
    setOnline(false)
    const wrapper = await open()

    await fill(wrapper, '050')
    expect(disabled(wrapper)).toBe(true)
    expect(wrapper.find('[data-test="paper"]').text()).toContain(
      messages.en.validation.duplicatePaperNo,
    )

    await type(wrapper, 'paper', '051')
    await settle()
    await check(wrapper, 'checked')
    await submit(wrapper)
    await press(wrapper, 'next')
    await fill(wrapper, '051')

    expect(disabled(wrapper)).toBe(true)
    expect(await queued()).toHaveLength(1)
  })

  it('queues with the same key when the server does not answer', async () => {
    api.enter.mockRejectedValue(answer(503))
    const wrapper = await open()
    await fill(wrapper)
    await submit(wrapper)

    const [entry] = await queued()
    expect(entry!.payload.entryKey).toBe(api.enter.mock.calls[0]![0].entryKey)
    expect(wrapper.find('[data-test="queued"]').exists()).toBe(true)
  })

  it('shows a server error instead of queueing, and keeps the key until the form changes', async () => {
    api.enter.mockRejectedValue(answer(500))
    const wrapper = await open()
    await fill(wrapper)
    await submit(wrapper)
    await submit(wrapper)
    await type(wrapper, 'dose-0', '20 ml')
    await settle()
    await check(wrapper, 'checked')
    await submit(wrapper)

    const keys = api.enter.mock.calls.map((call) => call[0].entryKey)
    expect(keys[1]).toBe(keys[0])
    expect(keys[2]).not.toBe(keys[0])
    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
    expect(await queued()).toHaveLength(0)
  })

  it('does not queue under another user who signed in while the save was waiting', async () => {
    let fail!: (error: unknown) => void
    api.enter.mockReturnValue(new Promise((_, reject) => (fail = reject)))
    const wrapper = await open()
    await fill(wrapper)
    await submit(wrapper)

    const next = testUser({ id: 'u-next', username: 'next.user', permissions: ALL })
    closeVault()
    await openVault({ id: next.id, username: next.username }, 'pw')
    useAuthStore().user = next
    await settle()
    fail(answer(0))
    await settle()

    expect(await listEntries()).toHaveLength(0)
  })

  it('keeps what was typed when the connection drops', async () => {
    const wrapper = await open()
    await fill(wrapper)

    setOnline(false)
    await settle()
    await submit(wrapper)

    expect((await queued())[0]!.payload).toMatchObject({ visitId: 11, paperNo: 'P-000123' })
  })

  it('cannot save offline on a computer that is not set up', async () => {
    await resetOfflineStore()
    closeVault()
    setOnline(false)
    const wrapper = await open()

    expect(wrapper.find('[data-test="offline"]').text()).toContain(m.offline)
    expect(disabled(wrapper)).toBe(true)
  })

  it('says so when the server does not answer and nothing is stored here', async () => {
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'REC1', department: 'Pharmacy', wardMain: false }, 'c')
    await openVault({ id: testUser().id, username: testUser().username }, 'pw')
    api.entryData.mockRejectedValue(answer(503))

    const wrapper = await open()

    expect(wrapper.find('[data-test="error"]').text()).toContain(messages.en.error.unknown)
  })

  async function choose(wrapper: Page, test: string, file: File) {
    const input = wrapper.find(`[data-test="${test}"] input[type="file"]`)
    Object.defineProperty(input.element, 'files', { value: [file], configurable: true })
    await input.trigger('change')
    await settle()
  }
  const photo = new File(['x'], 'paper.jpg', { type: 'image/jpeg' })

  it('takes a photo of the paper after saving, without ever waiting for one', async () => {
    api.addPhoto.mockResolvedValue(undefined)
    const wrapper = await open()
    await fill(wrapper)
    await submit(wrapper)
    const done = () => wrapper.find('[data-test="done"]')
    expect(done().text()).toContain(m.noPhoto)

    await choose(wrapper, 'done-photo', photo)

    expect(api.addPhoto).toHaveBeenCalledWith(1, photo)
    expect(done().text()).toContain(m.photoAdded)
    expect(done().text()).not.toContain(m.noPhoto)
  })

  it('shows why a photo was refused', async () => {
    api.addPhoto.mockRejectedValue(
      answer(400, { fieldErrors: [{ field: 'file', messageKey: 'validation.DocumentType' }] }),
    )
    const wrapper = await open()

    await choose(wrapper, 'photo-9', photo)

    expect(wrapper.find('[data-test="photo-9"]').text()).toContain(
      messages.en.validation.DocumentType,
    )
  })

  it('says a prescription saved here gets its photo from the ready list later', async () => {
    const { wrapper, card } = await queue()

    expect(card()).toContain(m.photoLater)
    expect(wrapper.find('[data-test="done-photo"]').exists()).toBe(false)
  })

  it('drops "no photo" from the saved card when the photo is added in the ready list', async () => {
    api.addPhoto.mockResolvedValue(undefined)
    api.enter.mockResolvedValue({ id: 9, rxNo: 'RX-000009', paperNo: 'P-000123' })
    const wrapper = await open()
    await fill(wrapper)
    await submit(wrapper)

    await choose(wrapper, 'photo-9', photo)

    expect(wrapper.find('[data-test="done-photo"]').text()).not.toContain(m.noPhoto)
  })

  it('does not send a user without the ready list to it for the photo', async () => {
    api.enter.mockRejectedValue(answer(503))
    const wrapper = await open(['prescription.enter', 'prescription.verify'])
    await fill(wrapper)
    await submit(wrapper)

    const card = wrapper.find('[data-test="done"]').text()
    expect(card).toContain(m.photoLaterOther)
    expect(card).not.toContain(m.photoLater)
  })

  it('opens the photo of a listed prescription by a link', async () => {
    api.queue.mockResolvedValue({
      items: [{ ...queuedRow, hasPhoto: true }],
      page: 0,
      totalPages: 1,
    })
    api.photoLink.mockResolvedValue({ url: 'https://files.example/paper', expiresAt: '' })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    const wrapper = await open()
    expect(wrapper.find('[data-test="photo-9"]').text()).not.toContain(m.noPhoto)

    await press(wrapper, 'view-photo')

    expect(api.photoLink).toHaveBeenCalledWith(9)
    expect(click).toHaveBeenCalled()
  })

  it('lists what is ready to dispense and marks one entered in error with a reason', async () => {
    const wrapper = await open()
    expect(wrapper.find('[data-test="ready"]').text()).toContain('RX-000009')
    api.queue.mockResolvedValue({ items: [], page: 0, totalPages: 0 })

    await press(wrapper, 'mark-9')
    const confirm = () => wrapper.find('[data-test="confirm-error"]')
    expect(confirm().attributes('disabled')).toBeDefined()
    await wrapper.find('[data-test="reason"] textarea').setValue(' Typed twice ')
    await wrapper.find('[data-test="error-form"]').trigger('submit')
    await settle()

    expect(api.enteredInError).toHaveBeenCalledWith(9, 'Typed twice')
    expect(wrapper.find('[data-test="ready"]').text()).toContain(m.readyEmpty)
  })

  it('goes back to the last page when marking empties the one shown', async () => {
    const first = { ...queuedRow, id: 8, rxNo: 'RX-000008' }
    api.queue.mockResolvedValue({ items: [first], page: 0, totalPages: 2 })
    const wrapper = await open()
    api.queue.mockResolvedValue({ items: [queuedRow], page: 1, totalPages: 2 })
    await press(wrapper, 'ready-next')
    api.queue.mockImplementation((page: number) =>
      Promise.resolve({ items: page ? [] : [first], page, totalPages: 1 }),
    )

    await press(wrapper, 'mark-9')
    await wrapper.find('[data-test="reason"] textarea').setValue('Typed twice')
    await wrapper.find('[data-test="error-form"]').trigger('submit')
    await settle()

    expect(api.queue).toHaveBeenLastCalledWith(0)
    expect(wrapper.find('[data-test="ready"]').text()).toContain('RX-000008')
  })

  it('drops the error of a failed list once it loads again', async () => {
    api.queue.mockRejectedValueOnce(answer(500))
    const wrapper = await open()
    const ready = () => wrapper.find('[data-test="ready"]').text()
    expect(ready()).toContain(messages.en.error.unknown)

    setOnline(false)
    await settle()
    setOnline(true)
    await settle()

    expect(ready()).toContain('RX-000009')
    expect(ready()).not.toContain(messages.en.error.unknown)
  })

  it('lets the pharmacist try a failed list again', async () => {
    api.queue.mockRejectedValueOnce(answer(503))
    const wrapper = await open()

    await press(wrapper, 'ready-retry')

    expect(wrapper.find('[data-test="ready"]').text()).toContain('RX-000009')
    expect(wrapper.find('[data-test="ready-retry"]').exists()).toBe(false)
  })

  it('says when the prescription is no longer waiting', async () => {
    api.enteredInError.mockRejectedValue(answer(409))
    const wrapper = await open()

    await press(wrapper, 'mark-9')
    await wrapper.find('[data-test="reason"] textarea').setValue('Wrong patient')
    await wrapper.find('[data-test="error-form"]').trigger('submit')
    await settle()

    expect(wrapper.find('[data-test="ready"]').text()).toContain(m.notWaiting)
    expect(api.queue).toHaveBeenCalledTimes(2)
  })

  it('does not ask for the list without a connection', async () => {
    setOnline(false)
    const wrapper = await open()

    expect(wrapper.find('[data-test="ready"]').text()).toContain(m.readyOffline)
    expect(api.queue).not.toHaveBeenCalled()
  })
})

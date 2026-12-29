import { flushPromises, type VueWrapper } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { messages } from '../core/i18n'
import { transaction } from '../core/offline/db'
import { DEVICE_KEY, readDeviceRow, saveDevice } from '../core/offline/device'
import { addEntry } from '../core/offline/outbox'
import { sendChanges, type UploadResponse } from '../core/offline/uploadApi'
import { fetchWarnAfterHours } from '../core/offline/uploadPolicyApi'
import { closeVault, openVault } from '../core/offline/vault'
import { mountApp, testUser } from '../test/mountApp'
import { resetOfflineStore } from '../test/offline'

vi.mock('../core/offline/uploadApi', () => ({ sendChanges: vi.fn(), sessionUserId: () => 'u1' }))
vi.mock('../core/offline/uploadPolicyApi', () => ({ fetchWarnAfterHours: vi.fn() }))

const user = () => testUser({ permissions: ['patient.create'] })
const en = messages.en.shell
const text = (wrapper: VueWrapper, selector: string) => wrapper.get(selector).text()

let connected: boolean
function setConnected(value: boolean) {
  connected = value
  window.dispatchEvent(new Event(value ? 'online' : 'offline'))
}

describe('this computer’s upload state in the header', () => {
  beforeEach(async () => {
    vi.resetAllMocks()
    vi.spyOn(navigator, 'onLine', 'get').mockImplementation(() => connected)
    connected = true
    sessionStorage.clear()
    document.body.innerHTML = ''
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
    await openVault(user(), 'pw')
    vi.mocked(fetchWarnAfterHours).mockResolvedValue(4)
  })
  afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
  })

  it('goes Online, Offline with the number waiting, Uploading, then Online', async () => {
    let answer!: (response: UploadResponse) => void
    vi.mocked(sendChanges).mockReturnValue(new Promise((resolve) => (answer = resolve)))
    const { wrapper } = await mountApp('/dev/offline-sample', user())
    await vi.waitFor(() => expect(wrapper.find('input[name="firstName"]').exists()).toBe(true))
    expect(text(wrapper, '.connection-pill')).toBe(en.online)

    setConnected(false)
    await flushPromises()
    expect(text(wrapper, '.connection-pill')).toBe(en.offline)

    await wrapper.get('input[name="firstName"]').setValue('Nimali')
    await wrapper.get('input[name="mobile"]').setValue('0771234567')
    await wrapper.get('form').trigger('submit')
    await vi.waitFor(() =>
      expect(text(wrapper, '.connection-pill')).toBe(en.offlineWaiting.replace('{count}', '1')),
    )
    expect(sendChanges).not.toHaveBeenCalled()

    setConnected(true)
    await vi.waitFor(() => expect(text(wrapper, '.connection-pill')).toBe(en.uploading))

    answer({
      results: [{ seq: 1, status: 'APPLIED', code: null, entityId: 'PID1', replayed: false }],
    })
    await vi.waitFor(() => expect(text(wrapper, '.connection-pill')).toBe(en.online))
  })

  it('warns on every screen once a change has waited as long as the setting says', async () => {
    const saved = new Date('2026-03-01T08:00:00Z')
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(saved)
    await addEntry({ entity: 'patient', type: 'patient.register', payload: {} })
    connected = false

    vi.setSystemTime(saved.getTime() + 3 * 3_600_000)
    // Fetched while a connection was there, then kept on the computer.
    await transaction(['device'], 'readwrite', async (tx) => {
      const row = await readDeviceRow(tx)
      tx.objectStore('device').put({ ...row, warnAfterHours: 4 }, DEVICE_KEY)
    })
    const early = await mountApp('/', user())
    await vi.waitFor(() => expect(text(early.wrapper, '.connection-pill')).toContain('1'))
    expect(early.wrapper.find('[data-test="upload-overdue"]').exists()).toBe(false)
    early.wrapper.unmount()

    vi.setSystemTime(saved.getTime() + 5 * 3_600_000)
    const late = await mountApp('/', user())
    await vi.waitFor(() =>
      expect(late.wrapper.get('[data-test="upload-overdue"]').text()).toContain('4'),
    )
    late.wrapper.unmount()
  })

  it('keeps the time limit on the computer when it can reach the server', async () => {
    vi.mocked(sendChanges).mockReturnValue(new Promise(() => {}))
    vi.mocked(fetchWarnAfterHours).mockResolvedValue(6)
    const { wrapper } = await mountApp('/', user())
    await vi.waitFor(async () =>
      expect((await transaction(['device'], 'readonly', readDeviceRow))?.warnAfterHours).toBe(6),
    )
    wrapper.unmount()
  })
})

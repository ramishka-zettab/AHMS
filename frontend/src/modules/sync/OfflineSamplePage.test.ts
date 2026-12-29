import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { messages } from '../../core/i18n'
import { saveDevice } from '../../core/offline/device'
import { addEntry, listEntries, readEntry, settleEntry } from '../../core/offline/outbox'
import { closeVault, openVault, replaceVault } from '../../core/offline/vault'
import { mountApp, testUser } from '../../test/mountApp'
import { resetOfflineStore } from '../../test/offline'

vi.mock('../../core/offline/uploadApi', () => ({ sendChanges: vi.fn(), sessionUserId: () => null }))

const user = () => testUser({ permissions: ['patient.create'] })

describe('offline sample', () => {
  beforeEach(async () => {
    sessionStorage.clear()
    document.body.innerHTML = ''
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
  })

  it('saves a quick registration with a temporary number and shows its status', async () => {
    await openVault(user(), 'pw')
    const { wrapper } = await mountApp('/dev/offline-sample', user())
    await vi.waitFor(() => expect(wrapper.find('input[name="firstName"]').exists()).toBe(true))
    await wrapper.get('input[name="firstName"]').setValue('Nimali')
    await wrapper.get('input[name="mobile"]').setValue('0771234567')
    await wrapper.get('form').trigger('submit')

    await vi.waitFor(() =>
      expect(wrapper.text()).toContain(messages.en.offline.sample.status.PENDING),
    )
    expect(wrapper.text()).toContain('TMP-REC1-0001')
    const entry = await readEntry((await listEntries())[0]!)
    expect(entry.type).toBe('patient.register')
    expect(JSON.parse(entry.payload!)).toMatchObject({
      tempNumber: 'TMP-REC1-0001',
      quick: true,
      registration: { firstName: 'Nimali', mobile: '0771234567', privacyNotice: { signed: true } },
    })
    expect(wrapper.get('input[name="firstName"]').element).toHaveProperty('value', '')
  })

  it('leaves out rows that only a replaced key can read, and still saves', async () => {
    await openVault(user(), 'old')
    await addEntry({ entity: 'patient', type: 'patient.register', payload: {} })
    await settleEntry(1, { status: 'REJECTED', code: 'VALIDATION_FAILED' })
    await openVault(user(), 'new')
    await replaceVault()
    const { wrapper } = await mountApp('/dev/offline-sample', user())
    await vi.waitFor(() => expect(wrapper.find('input[name="firstName"]').exists()).toBe(true))
    await wrapper.get('input[name="firstName"]').setValue('Nimali')
    await wrapper.get('input[name="mobile"]').setValue('0771234567')
    await wrapper.get('form').trigger('submit')

    await vi.waitFor(() => expect(wrapper.findAll('.sample-entry')).toHaveLength(1))
    expect(wrapper.get('.sample-entry').text()).toContain('TMP-REC1-0001')
    expect(wrapper.text()).not.toContain(messages.en.error.unknown)
  })

  it('says why it cannot save while the store is locked', async () => {
    const { wrapper } = await mountApp('/dev/offline-sample', user())
    await flushPromises()
    await vi.waitFor(() =>
      expect(wrapper.text()).toContain(messages.en.offline.blocked.STORE_LOCKED),
    )
  })
})

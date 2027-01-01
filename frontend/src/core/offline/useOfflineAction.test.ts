import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { resetOfflineStore } from '../../test/offline'
import { useAuthStore } from '../auth/authStore'
import { loadDevice, saveDevice } from './device'
import { listEntries } from './outbox'
import { useOfflineAction, type OfflineMode } from './useOfflineAction'
import { closeVault, openVault } from './vault'

vi.mock('./uploadService', () => ({ kickUpload: vi.fn() }))

const user = { id: 'u1', username: 'a', displayName: 'A', roles: [], permissions: [] }
const send = vi.fn(async (payload: { n: number }) => `direct ${payload.n}`)

async function computer(setUp: 'none' | 'ordinary' | 'wardMain') {
  if (setUp === 'none') return void (await loadDevice())
  await saveDevice(
    { shortName: 'REC1', department: 'Reception', wardMain: setUp === 'wardMain' },
    'c',
  )
  await openVault(user, 'pw')
}
const connection = (online: boolean) => vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(online)

async function action(mode: OfflineMode, ward?: () => string) {
  let result!: ReturnType<typeof useOfflineAction<{ n: number }, string>>
  mount(
    defineComponent(() => {
      result = useOfflineAction({ mode, ward, entity: 'patient', type: 'patient.register', send })
      return () => h('div')
    }),
  )
  await flushPromises()
  return result
}

describe('useOfflineAction', () => {
  beforeEach(async () => {
    vi.restoreAllMocks()
    send.mockClear()
    closeVault()
    await resetOfflineStore()
    await loadDevice()
    setActivePinia(createPinia())
    useAuthStore().apply({ accessToken: 'a', refreshToken: 'r', user })
  })

  it.each([
    ['OFFLINE_OK', 'ordinary', true, 'outbox'],
    ['OFFLINE_OK', 'ordinary', false, 'outbox'],
    ['OFFLINE_OK', 'none', true, 'COMPUTER_NOT_SET_UP'],
    ['OFFLINE_OK', 'none', false, 'COMPUTER_NOT_SET_UP'],
    ['WARD_MAIN_ONLY', 'wardMain', true, 'outbox'],
    ['WARD_MAIN_ONLY', 'wardMain', false, 'outbox'],
    ['WARD_MAIN_ONLY', 'ordinary', true, 'direct'],
    ['WARD_MAIN_ONLY', 'ordinary', false, 'WARD_MAIN_ONLY'],
    ['WARD_MAIN_ONLY', 'none', true, 'direct'],
    ['NEEDS_CONNECTION', 'wardMain', true, 'direct'],
    ['NEEDS_CONNECTION', 'wardMain', false, 'NEEDS_CONNECTION'],
  ] as const)('%s on a %s computer, online %s: %s', async (mode, setUp, online, expected) => {
    await computer(setUp)
    connection(online)
    const it = await action(mode)
    const answer = await it.run({ n: 1 })
    if (expected === 'outbox') {
      expect(answer).toEqual({ saved: true, entryId: 1 })
      expect(send).not.toHaveBeenCalled()
    } else if (expected === 'direct') {
      expect(answer).toBe('direct 1')
      expect(await listEntries()).toHaveLength(0)
    } else {
      expect(it.allowed.value).toBe(false)
      expect(it.blockedReason.value).toBe(expected)
      expect(answer).toBeUndefined()
      expect(send).not.toHaveBeenCalled()
      expect(await listEntries()).toHaveLength(0)
    }
  })

  it.each([
    [' reception ', true, 'outbox'],
    ['RECEPTION', false, 'outbox'],
    ['W2', true, 'direct'],
    ['W2', false, 'WARD_MAIN_ONLY'],
  ])(
    'the main computer of Reception, for ward %s, online %s: %s',
    async (ward, online, expected) => {
      await computer('wardMain')
      connection(online)
      const it = await action('WARD_MAIN_ONLY', () => ward)
      const answer = await it.run({ n: 1 })
      expect(it.blockedReason.value).toBe(expected === 'WARD_MAIN_ONLY' ? expected : null)
      expect(await listEntries()).toHaveLength(expected === 'outbox' ? 1 : 0)
      expect(send).toHaveBeenCalledTimes(expected === 'direct' ? 1 : 0)
      expect(answer === undefined).toBe(expected === 'WARD_MAIN_ONLY')
    },
  )

  it('is blocked while the store is locked', async () => {
    await computer('ordinary')
    closeVault()
    const it = await action('OFFLINE_OK')
    expect(it.blockedReason.value).toBe('STORE_LOCKED')
    expect(await it.run({ n: 1 })).toBeUndefined()
  })

  it('saves one entry for a double click', async () => {
    await computer('ordinary')
    const it = await action('OFFLINE_OK')
    const first = it.run({ n: 1 })
    expect(it.busy.value).toBe(true)
    await Promise.all([first, it.run({ n: 1 })])
    expect(it.busy.value).toBe(false)
    expect(await listEntries()).toHaveLength(1)
  })
})

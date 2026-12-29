import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import { createAppI18n } from '../../core/i18n'
import { putRecord } from '../../core/offline/localStore'
import { closeVault, openVault } from '../../core/offline/vault'
import { resetOfflineStore } from '../../test/offline'
import type { ReferenceDataApi } from './api'
import { useReferenceList } from './useReferenceList'

const user = { id: 'u1', username: 'a', displayName: 'A', roles: [], permissions: [] }
const item = (code: string, active = true) => ({
  code,
  labels: { en: code, si: null, ta: null },
  sortOrder: 1,
  active,
})
const down = () =>
  ({ getList: vi.fn().mockRejectedValue(new Error('down')) }) as unknown as ReferenceDataApi

async function list(api: ReferenceDataApi) {
  let result!: ReturnType<typeof useReferenceList>
  mount(
    defineComponent(() => {
      result = useReferenceList('gender', api)
      return () => h('div')
    }),
    { global: { plugins: [createAppI18n('en')] } },
  )
  await vi.waitFor(() => expect(result.loading.value).toBe(false))
  await flushPromises()
  return result
}

describe('useReferenceList', () => {
  beforeEach(async () => {
    closeVault()
    await resetOfflineStore()
  })

  it('uses the pulled copy when the server cannot be asked', async () => {
    await openVault(user, 'pw')
    await putRecord('snapshot', 'referenceData', {
      version: 'v',
      lists: [{ key: 'gender', name: 'Gender', items: [item('F'), item('X', false)] }],
    })
    const result = await list(down())
    expect(result.options.value).toEqual([{ value: 'F', title: 'F' }])
    expect(result.failed.value).toBe(false)
  })

  it('fails when there is no pulled copy', async () => {
    await openVault(user, 'pw')
    expect((await list(down())).failed.value).toBe(true)
  })

  it('fails when the local store is closed', async () => {
    expect((await list(down())).failed.value).toBe(true)
  })
})

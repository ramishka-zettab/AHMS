import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n } from '../../core/i18n'
import { testUser } from '../../test/mountApp'
import type { Store1Api, Store1Item } from './api'
import Store1Page from './Store1Page.vue'

const row: Store1Item = {
  stock: {
    itemId: 5,
    code: 'M5',
    nameEn: 'Sample oil',
    nameSi: null,
    nameTa: null,
    baseUnit: 'ML',
    onHand: 700,
    usable: 500,
    reorderLevel: 1000,
    low: true,
  },
  unit: 'BOTTLE',
  cartonSize: 24,
}

function fakeApi(overrides: Partial<Store1Api> = {}): Store1Api {
  return {
    items: vi
      .fn()
      .mockResolvedValue({ items: [row], page: 0, size: 20, totalItems: 1, totalPages: 1 }),
    lots: vi.fn().mockResolvedValue({
      item: row.stock,
      lots: [
        {
          lotId: 1,
          lotNo: 'SOON',
          expiryDate: '2027-02-01',
          state: 'AVAILABLE',
          onHand: 700,
          expired: false,
          expiring: true,
        },
      ],
    }),
    checkImport: vi.fn(),
    importFile: vi.fn(),
    ...overrides,
  }
}

async function render(api: Store1Api, permissions: string[], limited: string[] = []) {
  const auth = useAuthStore()
  auth.apply({
    accessToken: 'test-access',
    refreshToken: 'test-refresh',
    user: testUser({ permissions, limitedPermissions: limited }),
  })
  const wrapper = mount(Store1Page, {
    props: { api, refApi: { active: vi.fn().mockResolvedValue({ lists: [] }) } as never },
    global: { plugins: [createAppVuetify(), createAppI18n()] },
  })
  await flushPromises()
  return wrapper
}

describe('Store1Page', () => {
  beforeEach(() => setActivePinia(createPinia()))

  it('lists items with the carton, the low mark and their batches', async () => {
    const api = fakeApi()
    const wrapper = await render(api, ['store1.view'])

    const item = wrapper.get('[data-test="row-5"]')
    expect(item.text()).toContain('24 BOTTLE per carton')
    expect(item.text()).toContain('Low stock')
    await wrapper.get('[data-test="item-5"]').trigger('click')
    await flushPromises()

    expect(api.lots).toHaveBeenCalledWith(5)
    expect(wrapper.get('[data-test="batches"]').text()).toContain('SOON')
    expect(wrapper.get('[data-test="batches"]').text()).toContain('Expires soon')
  })

  it('offers the import only to a full receive grant', async () => {
    const readOnly = await render(fakeApi(), ['store1.view', 'store1.receive'], ['store1.receive'])
    expect(readOnly.find('[data-test="open-import"]').exists()).toBe(false)

    const keeper = await render(fakeApi(), ['store1.view', 'store1.receive'])
    await keeper.get('[data-test="open-import"]').trigger('click')
    expect(keeper.get('[data-test="import"]').text()).toContain('carton_size')
  })

  it('says when the list cannot be loaded', async () => {
    const items = vi.fn().mockRejectedValue(new ApiRequestError(500, UNKNOWN_ERROR))
    const wrapper = await render(fakeApi({ items }), ['store1.view'])

    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
  })
})

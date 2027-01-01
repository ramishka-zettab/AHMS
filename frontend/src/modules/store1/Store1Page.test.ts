import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n } from '../../core/i18n'
import { mountApp, testUser } from '../../test/mountApp'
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
    dashboard: vi.fn(),
    requests: vi.fn(),
    issue: vi.fn(),
    reject: vi.fn(),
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

  it('says a search found nothing, not that the store is empty', async () => {
    const api = fakeApi()
    const wrapper = await render(api, ['store1.view'])
    vi.mocked(api.items).mockResolvedValue({
      items: [],
      page: 0,
      size: 20,
      totalItems: 0,
      totalPages: 0,
    })

    await wrapper.get('[data-test="query"] input').setValue('zzz')
    await wrapper.get('[data-test="search-form"]').trigger('submit')
    await flushPromises()

    expect(wrapper.get('[data-test="no-items"]').text()).toBe('No item matches this search.')
  })

  it('drops a batch answer that arrives after a new search', async () => {
    let answer: (value: unknown) => void = () => {}
    const lots = vi.fn().mockReturnValue(new Promise((resolve) => (answer = resolve)))
    const wrapper = await render(fakeApi({ lots }), ['store1.view'])

    await wrapper.get('[data-test="item-5"]').trigger('click')
    await wrapper.get('[data-test="search-form"]').trigger('submit')
    answer({ item: row.stock, lots: [] })
    await flushPromises()

    expect(wrapper.find('[data-test="batches"]').exists()).toBe(false)
  })

  it('keeps the list error when a batch load succeeds', async () => {
    const api = fakeApi()
    const wrapper = await render(api, ['store1.view'])
    vi.mocked(api.items).mockRejectedValue(new ApiRequestError(500, UNKNOWN_ERROR))

    await wrapper.get('[data-test="search-form"]').trigger('submit')
    await flushPromises()
    await wrapper.get('[data-test="item-5"]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
  })

  it('sends the file, names the columns in its own words and stops when offline', async () => {
    const checkImport = vi.fn().mockResolvedValue({
      rowsRead: 1,
      rowsOk: 0,
      imported: 0,
      unknownColumns: [],
      missingColumns: [],
      rejected: [
        { row: 2, issues: [{ field: 'reorderLevel', messageKey: 'validation.PositiveOrZero' }] },
      ],
    })
    const wrapper = await render(fakeApi({ checkImport }), ['store1.view', 'store1.receive'])
    await wrapper.get('[data-test="open-import"]').trigger('click')
    const file = new File(['x'], 'list.csv')
    const input = wrapper.get('[data-test="file"]')
    Object.defineProperty(input.element, 'files', { value: [file] })
    await input.trigger('change')

    await wrapper.get('[data-test="check"]').trigger('click')
    await flushPromises()
    expect(checkImport).toHaveBeenCalledWith(file)
    expect(wrapper.get('[data-test="report"]').text()).toContain(
      'Reorder level (in the row’s unit)',
    )

    const onLine = vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    window.dispatchEvent(new Event('offline'))
    await flushPromises()
    expect(wrapper.get('[data-test="check"]').attributes('disabled')).toBeDefined()
    onLine.mockRestore()
  })

  it('is closed to a user without the key', async () => {
    const { router } = await mountApp('/stores/head-office', testUser({ permissions: [] }))

    expect(router.currentRoute.value.name).toBe('no-access')
  })
})

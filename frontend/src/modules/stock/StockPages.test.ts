import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Component } from 'vue'
import { createMemoryHistory } from 'vue-router'
import { createAppRouter } from '../../app/router'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages, type LocaleCode } from '../../core/i18n'
import { menuLabels, mountApp, testUser } from '../../test/mountApp'
import type { AlertLot, ItemLots, LedgerEntry, StockApi, StockItem } from './api'
import StockAlertsPage from './StockAlertsPage.vue'
import StockLedgerPage from './StockLedgerPage.vue'

const item: StockItem = {
  itemId: 5,
  code: 'T5',
  nameEn: 'Sample oil',
  nameSi: 'නියැදි තෙල්',
  nameTa: null,
  baseUnit: 'ML',
  onHand: 70,
  usable: 50,
  reorderLevel: null,
  low: false,
}

const entry = (id: number, overrides: Partial<LedgerEntry> = {}): LedgerEntry => ({
  id,
  eventAt: '2027-01-04T03:30:00Z',
  enteredAt: '2027-01-04T03:30:00.500Z',
  type: 'RECEIPT',
  qty: 100,
  balance: 100,
  lotNo: 'L1',
  expiryDate: '2027-06-30',
  refType: 'GRN',
  refId: '9',
  reversesId: null,
  by: 'Sample Pharmacist',
  ...overrides,
})

const itemLots: ItemLots = {
  item,
  lots: [
    {
      lotId: 1,
      lotNo: 'OLD',
      expiryDate: '2026-12-01',
      state: 'AVAILABLE',
      onHand: 20,
      expired: true,
      expiring: false,
    },
    {
      lotId: 2,
      lotNo: 'SOON',
      expiryDate: '2027-02-01',
      state: 'BLOCKED',
      onHand: 50,
      expired: false,
      expiring: true,
    },
  ],
}

const alertLot = (lotId: number, lotNo: string): AlertLot => ({
  ...item,
  lotId,
  lotNo,
  expiryDate: '2027-02-01',
  state: 'AVAILABLE',
  onHand: 3,
})

const pageOf = <T>(items: T[], totalPages = 1) => ({
  items,
  page: 0,
  size: 20,
  totalItems: items.length,
  totalPages,
})

function fakeApi(overrides: Partial<StockApi> = {}): StockApi {
  return {
    items: vi.fn().mockResolvedValue(pageOf([item])),
    ledger: vi.fn().mockResolvedValue(
      pageOf([
        entry(3, {
          type: 'DISPENSE',
          qty: -30,
          balance: 70,
          eventAt: '2027-01-03T03:30:00Z',
          enteredAt: '2027-01-04T05:00:00Z',
        }),
        entry(1),
      ]),
    ),
    lots: vi.fn().mockResolvedValue(itemLots),
    alertLots: vi
      .fn()
      .mockImplementation((status: string) =>
        Promise.resolve(
          pageOf([alertLot(status === 'EXPIRED' ? 1 : 2, status === 'EXPIRED' ? 'OLD' : 'SOON')]),
        ),
      ),
    alerts: vi.fn().mockResolvedValue({
      asOf: '2027-01-04',
      warningDays: 90,
      expired: 1,
      expiring: 1,
      lowStock: 1,
    }),
    ...overrides,
  }
}

const refApi = {
  getList: vi.fn().mockResolvedValue({
    items: [{ code: 'ML', labels: { en: 'ml', si: null, ta: null }, sortOrder: 1, active: true }],
  }),
}

async function mountPage(
  component: Component,
  props: Record<string, unknown>,
  permissions = ['inventory.view', 'inventory.adjust'],
  locale: LocaleCode = 'en',
) {
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().apply({
    accessToken: 'test-access',
    refreshToken: 'test-refresh',
    user: testUser({ permissions }),
  })
  const router = createAppRouter(createMemoryHistory())
  const wrapper = mount(component, {
    props: { refApi, ...props },
    global: {
      plugins: [pinia, createAppVuetify(), createAppI18n(locale), router],
    },
    attachTo: document.body,
  })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => sessionStorage.clear())
afterEach(() => {
  vi.restoreAllMocks()
  document.body.innerHTML = ''
})

describe('stock ledger page', () => {
  it('lists items to pick from, searches, and opens the chosen one', async () => {
    const api = fakeApi()
    const { wrapper, router } = await mountPage(StockLedgerPage, { api })
    expect(api.items).toHaveBeenCalledWith('', 0)
    await wrapper.find('[data-test="query"] input').setValue(' oil ')
    await wrapper.find('[data-test="search-form"]').trigger('submit')
    await flushPromises()
    expect(api.items).toHaveBeenLastCalledWith('oil', 0)
    const push = vi.spyOn(router, 'push')
    await wrapper.find('[data-test="item-5"]').trigger('click')
    expect(push).toHaveBeenCalledWith({ name: 'stock-ledger', params: { itemId: 5 } })
    expect(wrapper.find('[data-test="typed-note"]').text()).toBe(messages.en.stock.ledger.typedNote)
  })

  it('shows movements with balances, and the entry time only when it differs', async () => {
    const api = fakeApi()
    const { wrapper } = await mountPage(StockLedgerPage, { api, itemId: 5 })
    expect(api.ledger).toHaveBeenCalledWith(5, 0)
    const late = wrapper.find('[data-test="entry-3"]').text()
    expect(late).toContain(messages.en.stock.movement.DISPENSE)
    expect(late).toContain('-30')
    expect(late).toContain('70')
    expect(late).toContain('Sample Pharmacist')
    expect(wrapper.findAll('th').map((th) => th.text())).toContain(messages.en.stock.column.by)
    expect(wrapper.find('[data-test="entry-3"] [data-test="entered"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="entry-1"] [data-test="entered"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('Sample oil')
  })

  it('shows the batches with their status in words and a disabled write off on expired ones', async () => {
    const { wrapper } = await mountPage(StockLedgerPage, { api: fakeApi(), itemId: 5 })
    const expired = wrapper.find('[data-test="lot-1"]')
    expect(expired.text()).toContain(messages.en.stock.expired)
    const writeOff = expired.find('[data-test="write-off"]')
    expect(writeOff.attributes('disabled')).toBeDefined()
    expect(wrapper.find('[data-test="write-off-note"]').text()).toBe(
      messages.en.stock.writeOff.unavailable,
    )
    const soon = wrapper.find('[data-test="lot-2"]')
    expect(soon.text()).toContain(messages.en.stock.expiring)
    expect(soon.text()).toContain(messages.en.stock.lotState.BLOCKED)
    expect(soon.find('[data-test="write-off"]').exists()).toBe(false)
  })

  it('offers no write off without inventory.adjust', async () => {
    const { wrapper } = await mountPage(StockLedgerPage, { api: fakeApi(), itemId: 5 }, [
      'inventory.view',
    ])
    expect(wrapper.find('[data-test="write-off"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="write-off-note"]').exists()).toBe(false)
  })

  it('says in words which item is at or below its reorder level', async () => {
    const low = { ...item, reorderLevel: 60, low: true }
    const api = fakeApi({
      items: vi.fn().mockResolvedValue(pageOf([low])),
      lots: vi.fn().mockResolvedValue({ item: low, lots: [] }),
    })
    const { wrapper } = await mountPage(StockLedgerPage, { api, itemId: 5 })
    expect(wrapper.find('[data-test="item-5"]').text()).toContain(messages.en.stock.low)
    const header = wrapper.find('[data-test="reorder"]').text()
    expect(header).toContain('60')
    expect(header).toContain(messages.en.stock.low)
  })

  it('shows no reorder line for an item without a level', async () => {
    const { wrapper } = await mountPage(StockLedgerPage, { api: fakeApi(), itemId: 5 })
    expect(wrapper.find('[data-test="reorder"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="item-5"]').text()).not.toContain(messages.en.stock.low)
  })

  it('pages through the movements', async () => {
    const api = fakeApi({ ledger: vi.fn().mockResolvedValue(pageOf([entry(1)], 3)) })
    const { wrapper } = await mountPage(StockLedgerPage, { api, itemId: 5 })
    await wrapper.find('[data-test="ledger-next"]').trigger('click')
    expect(api.ledger).toHaveBeenLastCalledWith(5, 1)
  })

  it('says when the counter has no stock of the item', async () => {
    const missing = vi.fn().mockRejectedValue(new ApiRequestError(404, UNKNOWN_ERROR))
    const { wrapper } = await mountPage(StockLedgerPage, {
      api: fakeApi({ lots: missing, ledger: missing }),
      itemId: 99,
    })
    expect(wrapper.find('[data-test="error"]').text()).toBe(messages.en.stock.ledger.notFound)
  })

  it('clears a failed search once a search succeeds', async () => {
    const items = vi
      .fn()
      .mockRejectedValueOnce(new ApiRequestError(403, UNKNOWN_ERROR))
      .mockResolvedValue(pageOf([item]))
    const { wrapper } = await mountPage(StockLedgerPage, { api: fakeApi({ items }) })
    expect(wrapper.find('[data-test="search-error"]').text()).toBe(messages.en.error.http['403'])
    await wrapper.find('[data-test="search-form"]').trigger('submit')
    await flushPromises()
    expect(wrapper.find('[data-test="search-error"]').exists()).toBe(false)
  })

  it('drops the error of an item once the picker is shown again', async () => {
    const missing = vi.fn().mockRejectedValue(new ApiRequestError(404, UNKNOWN_ERROR))
    const { wrapper } = await mountPage(StockLedgerPage, {
      api: fakeApi({ lots: missing, ledger: missing }),
      itemId: 99,
    })
    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
    await wrapper.setProps({ itemId: undefined })
    await flushPromises()
    expect(wrapper.find('[data-test="error"]').exists()).toBe(false)
  })

  it('pages the picker with the term last searched, not what is being typed', async () => {
    const api = fakeApi({ items: vi.fn().mockResolvedValue(pageOf([item], 2)) })
    const { wrapper } = await mountPage(StockLedgerPage, { api })
    await wrapper.find('[data-test="query"] input').setValue('oil')
    await wrapper.find('[data-test="search-form"]').trigger('submit')
    await flushPromises()
    await wrapper.find('[data-test="query"] input').setValue('powder')
    await wrapper.find('[data-test="items-next"]').trigger('click')
    expect(api.items).toHaveBeenLastCalledWith('oil', 1)
  })

  it('drops a late answer for an item no longer shown', async () => {
    let release: (value: ItemLots) => void = () => {}
    const lots = vi
      .fn()
      .mockImplementationOnce(() => new Promise<ItemLots>((resolve) => (release = resolve)))
      .mockResolvedValue({ item: { ...item, itemId: 6, nameEn: 'Second' }, lots: [] })
    const { wrapper } = await mountPage(StockLedgerPage, { api: fakeApi({ lots }), itemId: 5 })
    await wrapper.setProps({ itemId: 6 })
    await flushPromises()
    release(itemLots)
    await flushPromises()
    expect(wrapper.find('h2').text()).toContain('Second')
    expect(wrapper.find('h2').text()).not.toContain('Sample oil')
  })

  it('shows the item name in the chosen language, falling back to English', async () => {
    const { wrapper } = await mountPage(StockLedgerPage, { api: fakeApi() }, undefined, 'si')
    expect(wrapper.text()).toContain('නියැදි තෙල්')
  })
})

describe('stock alerts page', () => {
  it('shows the date, the warning period and both lists with links to the ledger', async () => {
    const api = fakeApi()
    const { wrapper } = await mountPage(StockAlertsPage, { api })
    expect(api.alertLots).toHaveBeenCalledWith('EXPIRED', 0)
    expect(api.alertLots).toHaveBeenCalledWith('EXPIRING', 0)
    expect(wrapper.find('[data-test="count-expired"]').text()).toContain('1')
    expect(wrapper.find('[data-test="warning"]').text()).toContain('90')
    expect(wrapper.find('[data-test="EXPIRED"]').text()).toContain('OLD')
    expect(wrapper.find('[data-test="EXPIRING"]').text()).toContain('SOON')
    expect(wrapper.find('[data-test="EXPIRED"] a').attributes('href')).toBe('/pharmacy/stock/5')
    expect(
      wrapper.find('[data-test="EXPIRED"] [data-test="write-off"]').attributes('disabled'),
    ).toBeDefined()
    expect(wrapper.find('[data-test="EXPIRING"] [data-test="write-off"]').exists()).toBe(false)
  })

  it('lists the low stock with its level and a link to the ledger', async () => {
    const api = fakeApi({
      items: vi
        .fn()
        .mockResolvedValue(pageOf([{ ...item, usable: 7, reorderLevel: 60, low: true }], 2)),
    })
    const { wrapper } = await mountPage(StockAlertsPage, { api })
    expect(api.items).toHaveBeenCalledWith('', 0, true)
    expect(wrapper.find('[data-test="count-low"]').text()).toContain('1')
    const section = wrapper.find('[data-test="LOW"]')
    expect(section.text()).toContain('Sample oil')
    expect(section.text()).toContain('60 ml')
    expect(section.text()).toContain('7 ml')
    expect(section.find('a').attributes('href')).toBe('/pharmacy/stock/5')
    await wrapper.find('[data-test="LOW-next"]').trigger('click')
    expect(api.items).toHaveBeenLastCalledWith('', 1, true)
  })

  it('says when no warning period is set', async () => {
    const api = fakeApi({
      alerts: vi.fn().mockResolvedValue({
        asOf: '2027-01-04',
        warningDays: null,
        expired: 0,
        expiring: 0,
        lowStock: 0,
      }),
    })
    const { wrapper } = await mountPage(StockAlertsPage, { api })
    expect(wrapper.find('[data-test="warning"]').text()).toBe(messages.en.stock.alerts.noPeriod)
  })

  it('pages one list without touching the other', async () => {
    const api = fakeApi({ alertLots: vi.fn().mockResolvedValue(pageOf([alertLot(1, 'A')], 2)) })
    const { wrapper } = await mountPage(StockAlertsPage, { api })
    vi.mocked(api.alertLots).mockClear()
    await wrapper.find('[data-test="EXPIRING-next"]').trigger('click')
    await flushPromises()
    expect(vi.mocked(api.alertLots).mock.calls).toEqual([['EXPIRING', 1]])
  })

  it('shows a failure', async () => {
    const api = fakeApi({
      alerts: vi.fn().mockRejectedValue(new ApiRequestError(403, UNKNOWN_ERROR)),
    })
    const { wrapper } = await mountPage(StockAlertsPage, { api })
    expect(wrapper.find('[data-test="error"]').text()).toBe(messages.en.error.http['403'])
  })
})

describe('stock alerts page, one list at a time', () => {
  const forbidden = () => new ApiRequestError(403, UNKNOWN_ERROR)
  const listError = (list: string) => `[data-test="${list}"] [data-test="list-error"]`
  const click = async (wrapper: Awaited<ReturnType<typeof mountPage>>['wrapper'], name: string) => {
    await wrapper.find(`[data-test="${name}"]`).trigger('click')
    await flushPromises()
  }

  it('clears the error of a list once it loads', async () => {
    let fail = false
    const alertLots = vi.fn().mockImplementation(() => {
      if (fail) return Promise.reject(forbidden())
      return Promise.resolve(pageOf([alertLot(1, 'A')], 2))
    })
    const { wrapper } = await mountPage(StockAlertsPage, { api: fakeApi({ alertLots }) })
    fail = true
    await click(wrapper, 'EXPIRED-next')
    expect(wrapper.find(listError('EXPIRED')).text()).toBe(messages.en.error.http['403'])
    expect(wrapper.find(listError('EXPIRING')).exists()).toBe(false)
    fail = false
    await click(wrapper, 'EXPIRED-next')
    expect(wrapper.find(listError('EXPIRED')).exists()).toBe(false)
  })

  it('keeps the error of one list when another is paged', async () => {
    const alertLots = vi.fn().mockRejectedValue(forbidden())
    const items = vi.fn().mockResolvedValue(pageOf([{ ...item, reorderLevel: 60, low: true }], 2))
    const { wrapper } = await mountPage(StockAlertsPage, { api: fakeApi({ alertLots, items }) })
    await click(wrapper, 'LOW-next')
    expect(wrapper.find(listError('EXPIRED')).exists()).toBe(true)
  })

  it('drops an answer that a later request has overtaken', async () => {
    let release: (value: unknown) => void = () => {}
    const answer = (lotNo: string) => Promise.resolve(pageOf([alertLot(2, lotNo)], 3))
    let expiring = 0
    const alertLots = vi.fn().mockImplementation((status: string) => {
      if (status !== 'EXPIRING') return answer('OTHER')
      expiring += 1
      if (expiring === 2) return new Promise((resolve) => (release = resolve))
      return answer(expiring === 1 ? 'FIRST' : 'NEWEST')
    })
    const { wrapper } = await mountPage(StockAlertsPage, { api: fakeApi({ alertLots }) })
    await click(wrapper, 'EXPIRING-next')
    await click(wrapper, 'EXPIRING-next')
    release(pageOf([alertLot(2, 'OVERTAKEN')], 3))
    await flushPromises()
    expect(wrapper.find('[data-test="EXPIRING"]').text()).toContain('NEWEST')
    expect(wrapper.find('[data-test="EXPIRING"]').text()).not.toContain('OVERTAKEN')
  })

  it.each(['EXPIRING', 'LOW'])(
    'goes back to the last page when the %s list has shrunk past the one asked for',
    async (list) => {
      let shrunk = false
      const answer = (_: unknown, page: number) => {
        const result = shrunk
          ? pageOf(page === 0 ? [{ ...alertLot(2, 'LEFT'), reorderLevel: 1, low: true }] : [], 1)
          : pageOf([{ ...alertLot(2, 'BEFORE'), reorderLevel: 1, low: true }], 2)
        return Promise.resolve({ ...result, page })
      }
      const alertLots = vi.fn().mockImplementation(answer)
      const items = vi.fn().mockImplementation((q: string, page: number) => answer(q, page))
      const { wrapper } = await mountPage(StockAlertsPage, { api: fakeApi({ alertLots, items }) })
      shrunk = true
      await click(wrapper, `${list}-next`)
      const section = wrapper.find(`[data-test="${list}"]`)
      expect(section.findAll('tbody tr')).toHaveLength(1)
      expect(section.text()).not.toContain(messages.en.stock.alerts.none)
    },
  )
})

describe('stock screens access', () => {
  it.each(['/pharmacy/stock', '/pharmacy/stock/5', '/pharmacy/stock-alerts'])(
    '%s is kept from a user without inventory.view',
    async (path) => {
      const { router } = await mountApp(path, testUser({ permissions: ['pharmacy.dispense'] }))
      expect(router.currentRoute.value.name).toBe('no-access')
      expect(menuLabels()).not.toContain(messages.en.menu.stockLedger)
    },
  )

  it.each(['/pharmacy/stock', '/pharmacy/stock/5', '/pharmacy/stock-alerts'])(
    '%s needs a connection',
    async (path) => {
      vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
      const { wrapper } = await mountApp(path, testUser({ permissions: ['inventory.view'] }))
      expect(wrapper.find('[data-test="needs-connection"]').exists()).toBe(true)
    },
  )
})

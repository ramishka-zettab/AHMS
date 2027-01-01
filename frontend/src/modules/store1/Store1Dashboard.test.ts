import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory } from 'vue-router'
import { createAppRouter } from '../../app/router'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import type { Store1Api, Store1Dashboard as Data } from './api'
import Store1Dashboard from './Store1Dashboard.vue'

const oil = {
  itemId: 5,
  code: 'M5',
  nameEn: 'Sample oil',
  nameSi: null,
  nameTa: null,
  baseUnit: 'ML',
}

const data: Data = {
  items: 12,
  belowReorder: 3,
  expiring: 4,
  warningDays: 90,
  requestsToIssue: 1,
  lowStock: [{ ...oil, onHand: 40, usable: 40, reorderLevel: 100, low: true }],
  expiringBatches: [
    { ...oil, lotId: 1, lotNo: 'SOON', expiryDate: '2027-02-01', state: 'AVAILABLE', onHand: 40 },
  ],
  requests: [
    {
      id: 9,
      transferNo: 'TR-2027-000009',
      status: 'REQUESTED',
      requestedAt: '2027-01-01T08:00:00Z',
      lockVersion: 0,
      lines: [{ lineId: 1, itemName: 'Sample oil', baseUnitCode: 'ML', qtyRequested: 60 }],
    },
  ],
}

async function show(dashboard: ReturnType<typeof vi.fn>) {
  const wrapper = mount(Store1Dashboard, {
    props: {
      api: { dashboard } as unknown as Store1Api,
      refApi: { getList: vi.fn().mockResolvedValue({ items: [] }) } as never,
    },
    global: {
      plugins: [
        createPinia(),
        createAppVuetify(),
        createAppI18n('en'),
        createAppRouter(createMemoryHistory()),
      ],
    },
  })
  await flushPromises()
  return wrapper
}

enableAutoUnmount(afterEach)

describe('store 1 dashboard', () => {
  it('shows the four figures and the three lists', async () => {
    const wrapper = await show(vi.fn().mockResolvedValue(data))

    expect(wrapper.get('[data-test="figure-items"]').text()).toContain('12')
    expect(wrapper.get('[data-test="figure-low"]').text()).toContain('3')
    expect(wrapper.get('[data-test="figure-expiring"]').text()).toContain('within 90 days')
    expect(wrapper.get('[data-test="figure-requests"]').text()).toContain('1')
    expect(wrapper.get('[data-test="requests"]').text()).toContain('TR-2027-000009')
    expect(wrapper.get('[data-test="expiring-list"]').text()).toContain('SOON')
    expect(wrapper.get('[data-test="low-list"]').text()).toContain('Sample oil')
  })

  it('heads the low list with usable stock, and links only the requests figure', async () => {
    const wrapper = await show(vi.fn().mockResolvedValue(data))

    expect(wrapper.get('[data-test="low-list"]').text()).toContain(messages.en.stock.column.usable)
    expect(wrapper.get('[data-test="figure-low"]').attributes('href')).toBeUndefined()
    expect(wrapper.get('[data-test="figure-expiring"]').attributes('href')).toBeUndefined()
    expect(wrapper.get('[data-test="figure-requests"]').attributes('href')).toBeDefined()
  })

  it('leaves out requests for someone who may not see transfers', async () => {
    const wrapper = await show(
      vi.fn().mockResolvedValue({ ...data, requestsToIssue: null, requests: [] }),
    )

    expect(wrapper.find('[data-test="figure-requests"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="requests"]').exists()).toBe(false)
  })

  it('shows the error when the server refuses', async () => {
    const refused = new ApiRequestError(403, UNKNOWN_ERROR)
    const wrapper = await show(vi.fn().mockRejectedValue(refused))

    expect(wrapper.get('[data-test="dashboard-error"]').text()).toContain(
      messages.en.error.http['403'],
    )
  })
})

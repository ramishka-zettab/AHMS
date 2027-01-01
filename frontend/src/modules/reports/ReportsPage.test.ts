import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory } from 'vue-router'
import { createAppRouter } from '../../app/router'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { mountApp, testUser } from '../../test/mountApp'
import type { ReportsApi, ReportView } from './api'
import ReportsPage from './ReportsPage.vue'

const view = (totalPages = 1): ReportView => ({
  code: 'store-stock-movements',
  title: 'Store stock movements',
  from: '2027-01-01',
  to: '2027-01-07',
  columns: [
    { key: 'item', label: 'Item', numeric: false },
    { key: 'quantity', label: 'Quantity', numeric: true },
  ],
  rows: { items: [['Sample oil', '12.5']], page: 0, size: 20, totalItems: 1, totalPages },
})

function fakeApi(overrides: Partial<ReportsApi> = {}): ReportsApi {
  return {
    list: vi
      .fn()
      .mockResolvedValue([{ code: 'store-stock-movements', title: 'Store stock movements' }]),
    view: vi.fn().mockResolvedValue(view()),
    exportFile: vi.fn().mockResolvedValue(new Blob(['x'])),
    ...overrides,
  }
}

async function mountPage(api: ReportsApi, printer = vi.fn()) {
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().apply({
    accessToken: 'test-access',
    refreshToken: 'test-refresh',
    user: testUser({ permissions: ['report.view'] }),
  })
  const i18n = createAppI18n('en')
  const wrapper = mount(ReportsPage, {
    props: { api, printer },
    global: {
      plugins: [pinia, createAppVuetify(), i18n, createAppRouter(createMemoryHistory())],
    },
    attachTo: document.body,
  })
  await flushPromises()
  return { wrapper, i18n, printer }
}

type Page = Awaited<ReturnType<typeof mountPage>>['wrapper']
const click = async (wrapper: Page, name: string) => {
  await wrapper.find(`[data-test="${name}"]`).trigger('click')
  await flushPromises()
}
const show = async (wrapper: Page) => {
  await wrapper.find('[data-test="report-form"]').trigger('submit')
  await flushPromises()
}

beforeEach(() => sessionStorage.clear())
afterEach(() => {
  vi.restoreAllMocks()
  document.body.innerHTML = ''
})

describe('reports page', () => {
  it('shows the chosen report for the last seven days', async () => {
    const api = fakeApi()
    const { wrapper } = await mountPage(api)
    expect(api.list).toHaveBeenCalledWith('en')
    await show(wrapper)
    expect(api.view).toHaveBeenCalledWith(
      'store-stock-movements',
      { lang: 'en', range: 'LAST_7_DAYS' },
      0,
    )
    expect(wrapper.findAll('th').map((th) => th.text())).toEqual(['Item', 'Quantity'])
    expect(wrapper.find('tbody').text()).toContain('Sample oil')
    expect(wrapper.find('tbody').text()).toContain('12.5')
  })

  it('offers no period for a report of today and shows the date it is of', async () => {
    const api = fakeApi({
      list: vi
        .fn()
        .mockResolvedValue([{ code: 'store-stock', title: 'Store stock', snapshot: true }]),
    })
    const { wrapper } = await mountPage(api)

    expect(wrapper.find('[data-test="range"]').exists()).toBe(false)
    await show(wrapper)
    expect(wrapper.find('[data-test="period"]').text()).toBe('As of 2027-01-07')
  })

  it('asks for both dates of a custom range before calling the server', async () => {
    const api = fakeApi()
    const { wrapper } = await mountPage(api)
    const select = wrapper
      .findAllComponents({ name: 'VSelect' })
      .find((s) => s.attributes('data-test') === 'range')!
    select.vm.$emit('update:modelValue', 'CUSTOM')
    await flushPromises()
    await show(wrapper)
    expect(api.view).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain(messages.en.validation.NotNull)

    await wrapper.find('[data-test="from"] input').setValue('2027-01-01')
    await wrapper.find('[data-test="to"] input').setValue('2027-01-07')
    await show(wrapper)
    expect(api.view).toHaveBeenCalledWith(
      'store-stock-movements',
      { lang: 'en', range: 'CUSTOM', from: '2027-01-01', to: '2027-01-07' },
      0,
    )
  })

  it('downloads PDF and CSV and sends a print to the printer', async () => {
    const api = fakeApi()
    URL.createObjectURL = vi.fn().mockReturnValue('blob:x')
    URL.revokeObjectURL = vi.fn()
    const clicked = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    const { wrapper, printer } = await mountPage(api)
    const request = { lang: 'en', range: 'LAST_7_DAYS' }

    await click(wrapper, 'pdf')
    await click(wrapper, 'csv')
    await click(wrapper, 'print')

    expect(api.exportFile).toHaveBeenNthCalledWith(1, 'store-stock-movements', 'PDF', request)
    expect(api.exportFile).toHaveBeenNthCalledWith(2, 'store-stock-movements', 'CSV', request)
    expect(api.exportFile).toHaveBeenNthCalledWith(3, 'store-stock-movements', 'PRINT', request)
    expect(clicked).toHaveBeenCalledTimes(2)
    expect(printer).toHaveBeenCalledTimes(1)
  })

  it('says when a custom range ends before it starts', async () => {
    const api = fakeApi({
      view: vi.fn().mockRejectedValue(
        new ApiRequestError(400, {
          ...UNKNOWN_ERROR,
          fieldErrors: [{ field: 'to', messageKey: 'validation.DateOrder' }],
        }),
      ),
    })
    const { wrapper } = await mountPage(api)
    const select = wrapper
      .findAllComponents({ name: 'VSelect' })
      .find((s) => s.attributes('data-test') === 'range')!
    select.vm.$emit('update:modelValue', 'CUSTOM')
    await flushPromises()
    await wrapper.find('[data-test="from"] input').setValue('2027-01-07')
    await wrapper.find('[data-test="to"] input').setValue('2027-01-01')
    await show(wrapper)
    expect(wrapper.text()).toContain(messages.en.validation.DateOrder)
  })

  it('says why the server refused', async () => {
    const api = fakeApi({
      exportFile: vi.fn().mockRejectedValue(
        new ApiRequestError(400, {
          ...UNKNOWN_ERROR,
          fieldErrors: [{ field: 'range', messageKey: 'validation.TooManyRows' }],
        }),
      ),
    })
    const { wrapper } = await mountPage(api)
    await click(wrapper, 'pdf')
    expect(wrapper.text()).toContain(messages.en.validation.TooManyRows)
    expect(wrapper.find('[data-test="error"]').text()).toBe(messages.en.error.validation)
  })

  it('says when there is no report, and when there are no rows', async () => {
    const empty = fakeApi({ list: vi.fn().mockResolvedValue([]) })
    const none = await mountPage(empty)
    expect(none.wrapper.find('[data-test="no-reports"]').text()).toBe(messages.en.reports.none)
    expect(none.wrapper.find('[data-test="report-form"]').exists()).toBe(false)

    const noRows = fakeApi({
      view: vi.fn().mockResolvedValue({
        ...view(),
        rows: { items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 },
      }),
    })
    const { wrapper } = await mountPage(noRows)
    await show(wrapper)
    expect(wrapper.find('[data-test="no-rows"]').text()).toBe(messages.en.reports.empty)
  })

  it('asks again in the new language and pages through the rows', async () => {
    const api = fakeApi({
      view: vi.fn().mockImplementation((_code: string, _request: unknown, page: number) => {
        const first = view(2)
        return Promise.resolve({ ...first, rows: { ...first.rows, page } })
      }),
    })
    const { wrapper, i18n } = await mountPage(api)
    await show(wrapper)
    await click(wrapper, 'report-next')
    expect(api.view).toHaveBeenLastCalledWith(
      'store-stock-movements',
      { lang: 'en', range: 'LAST_7_DAYS' },
      1,
    )
    i18n.global.locale.value = 'ta'
    await flushPromises()
    expect(api.list).toHaveBeenLastCalledWith('ta')
    expect(api.view).toHaveBeenLastCalledWith(
      'store-stock-movements',
      { lang: 'ta', range: 'LAST_7_DAYS' },
      1,
    )
  })

  it('is closed without report.view', async () => {
    const { router } = await mountApp('/reports', testUser({ permissions: ['report.financial'] }))
    expect(router.currentRoute.value.name).toBe('no-access')
  })
})

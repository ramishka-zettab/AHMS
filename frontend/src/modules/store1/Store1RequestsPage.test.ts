import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { mountApp, testUser } from '../../test/mountApp'
import type { Store1Api, Transfer } from './api'
import Store1RequestsPage from './Store1RequestsPage.vue'

const request: Transfer = {
  id: 9,
  transferNo: 'TR-2027-000009',
  status: 'REQUESTED',
  requestedAt: '2027-01-01T08:00:00Z',
  lockVersion: 2,
  lines: [{ lineId: 1, itemName: 'Sample oil', baseUnitCode: 'ML', qtyRequested: 60 }],
}

const page = (items: Transfer[]) => ({
  items,
  page: 0,
  size: 20,
  totalItems: items.length,
  totalPages: 1,
})

function fakeApi(overrides: Record<string, unknown> = {}) {
  return {
    requests: vi.fn().mockResolvedValue(page([request])),
    issue: vi.fn().mockResolvedValue(undefined),
    reject: vi.fn().mockResolvedValue(undefined),
    ...overrides,
  }
}

async function render(
  api: ReturnType<typeof fakeApi>,
  permissions = ['store1.issue', 'transfer.issue'],
  limitedPermissions: string[] = [],
) {
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().apply({
    accessToken: 'test-access',
    refreshToken: 'test-refresh',
    user: testUser({ permissions, limitedPermissions }),
  })
  const wrapper = mount(Store1RequestsPage, {
    props: {
      api: api as unknown as Store1Api,
      refApi: { getList: vi.fn().mockResolvedValue({ items: [] }) } as never,
    },
    global: { plugins: [pinia, createAppVuetify(), createAppI18n('en')] },
  })
  await flushPromises()
  return wrapper
}

enableAutoUnmount(afterEach)

describe('store 1 requests', () => {
  it('issues the quantity typed, in the base unit, and reads the list again', async () => {
    const api = fakeApi()
    const wrapper = await render(api)

    await wrapper.get('[data-test="send-1"] input').setValue('40')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(api.issue).toHaveBeenCalledWith(9, 2, [{ lineId: 1, qty: 40, unitCode: 'ML' }])
    expect(api.requests).toHaveBeenCalledTimes(2)
    expect(wrapper.get('[data-test="done"]').text()).toContain('TR-2027-000009')
  })

  it('does not send nothing at all', async () => {
    const api = fakeApi()
    const wrapper = await render(api)

    await wrapper.get('[data-test="send-1"] input').setValue('0')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(api.issue).not.toHaveBeenCalled()
    expect(wrapper.get('[data-test="error"]').text()).toContain(
      messages.en.store1.requests.badQuantity,
    )
  })

  it('does not read a blank quantity as zero', async () => {
    const two: Transfer = {
      ...request,
      lines: [...request.lines, { ...request.lines[0]!, lineId: 2, itemName: 'Sample herb' }],
    }
    const api = fakeApi({ requests: vi.fn().mockResolvedValue(page([two])) })
    const wrapper = await render(api)

    await wrapper.get('[data-test="send-2"] input').setValue('')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(api.issue).not.toHaveBeenCalled()
    expect(wrapper.get('[data-test="error"]').text()).toContain(
      messages.en.store1.requests.badQuantity,
    )
  })

  it('keeps what was typed when the list is read again', async () => {
    const other: Transfer = {
      ...request,
      id: 10,
      lines: [{ ...request.lines[0]!, lineId: 2 }],
    }
    const api = fakeApi({ requests: vi.fn().mockResolvedValue(page([request, other])) })
    const wrapper = await render(api)

    await wrapper.get('[data-test="send-2"] input').setValue('20')
    await wrapper.get('[data-test="request-9"] form').trigger('submit')
    await flushPromises()

    const typed = wrapper.get('[data-test="send-2"] input').element as HTMLInputElement
    expect(typed.value).toBe('20')
  })

  it('goes back a page when the last request of a page is done', async () => {
    const pages = vi
      .fn()
      .mockResolvedValueOnce({ ...page([request]), page: 1, totalPages: 2 })
      .mockResolvedValueOnce({ ...page([]), page: 1 })
      .mockResolvedValueOnce(page([{ ...request, id: 10, transferNo: 'TR-2027-000010' }]))
    const wrapper = await render(fakeApi({ requests: pages }))

    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(pages).toHaveBeenLastCalledWith(0)
    expect(wrapper.text()).toContain('TR-2027-000010')
  })

  it('rejects only with a reason', async () => {
    const api = fakeApi()
    const wrapper = await render(api)

    await wrapper.get('[data-test="reject-9"]').trigger('click')
    expect(api.reject).not.toHaveBeenCalled()

    await wrapper.get('[data-test="reason-9"] input').setValue(' Not stocked ')
    await wrapper.get('[data-test="reject-9"]').trigger('click')
    await flushPromises()

    expect(api.reject).toHaveBeenCalledWith(9, 2, 'Not stocked')
  })

  it('sends one rejection when Enter is pressed twice', async () => {
    const api = fakeApi({ reject: vi.fn().mockReturnValue(new Promise(() => {})) })
    const wrapper = await render(api)
    const reason = wrapper.get('[data-test="reason-9"] input')
    await reason.setValue('Not stocked')

    await reason.trigger('keydown.enter')
    await reason.trigger('keydown.enter')

    expect(api.reject).toHaveBeenCalledTimes(1)
  })

  it('says why a conflicting issue was not done', async () => {
    const conflict = new ApiRequestError(409, UNKNOWN_ERROR)
    const wrapper = await render(fakeApi({ issue: vi.fn().mockRejectedValue(conflict) }))

    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(wrapper.get('[data-test="error"]').text()).toContain(
      messages.en.store1.requests.conflict,
    )
  })

  it('is read only without a full transfer.issue grant', async () => {
    const wrapper = await render(
      fakeApi(),
      ['store1.issue', 'transfer.issue'],
      ['store1.issue', 'transfer.issue'],
    )

    expect(wrapper.text()).toContain('TR-2027-000009')
    expect(wrapper.find('[data-test="issue-9"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="send-1"]').exists()).toBe(false)
  })

  it('cannot issue while offline', async () => {
    const online = vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const wrapper = await render(fakeApi())

    expect(wrapper.get('[data-test="offline"]').text()).toContain(
      messages.en.store1.requests.offline,
    )
    expect(wrapper.get('[data-test="issue-9"]').attributes('disabled')).toBeDefined()
    online.mockRestore()
  })

  it('is closed to a user without store1.issue', async () => {
    const { router } = await mountApp(
      '/stores/head-office/requests',
      testUser({ permissions: ['store1.view'] }),
    )

    expect(router.currentRoute.value.name).toBe('no-access')
    document.body.innerHTML = ''
  })
})

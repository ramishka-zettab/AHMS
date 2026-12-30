import { DOMWrapper, flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError } from '../../core/http/apiError'
import { createAppI18n, messages, type LocaleCode } from '../../core/i18n'
import { menuLabels, mountApp, testUser } from '../../test/mountApp'
import type { PriceItem, PriceListApi, PriceVersion } from './api'
import PriceListPage from './PriceListPage.vue'
import { hospitalToday } from './priceFields'

const version = (over: Partial<PriceVersion> = {}): PriceVersion => ({
  id: 7,
  amount: 900,
  previousAmount: 500,
  effectiveFrom: '2027-03-01',
  reason: 'සංශෝධන',
  status: 'PENDING',
  proposedBy: '41',
  proposedByName: 'Nimal',
  proposedAt: '2027-01-02T03:00:00Z',
  decidedBy: null,
  decidedByName: null,
  decidedAt: null,
  ...over,
})
const item = (over: Partial<PriceItem> = {}): PriceItem => ({
  id: 3,
  category: 'BED',
  nameEn: 'AC room',
  nameSi: 'වායුසමනය කළ කාමරය',
  nameTa: null,
  price: 500,
  pending: null,
  ...over,
})
const fakeApi = (rows: PriceItem[] = [item()], over: Partial<PriceListApi> = {}): PriceListApi => ({
  list: vi.fn().mockResolvedValue(rows),
  create: vi.fn().mockResolvedValue(undefined),
  history: vi.fn().mockResolvedValue([version({ status: 'APPROVED' })]),
  propose: vi.fn().mockResolvedValue(version()),
  approve: vi.fn().mockResolvedValue(version()),
  reject: vi.fn().mockResolvedValue(version()),
  ...over,
})
const conflict = new ApiRequestError(409, {
  code: 'CONFLICT',
  messageKey: 'error.http.409',
  fieldErrors: [],
  traceId: 't',
})

async function open(api = fakeApi(), userId = '42', locale: LocaleCode = 'en') {
  setActivePinia(createPinia())
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().user = testUser({ id: userId })
  const wrapper = mount(PriceListPage, {
    props: { api },
    attachTo: document.body,
    global: { plugins: [pinia, createAppVuetify(), createAppI18n(locale)] },
  })
  await flushPromises()
  return { wrapper, api }
}

const body = () => new DOMWrapper(document.body)

beforeEach(() => vi.restoreAllMocks())
afterEach(() => {
  document.body.innerHTML = ''
})

async function fillChange(amount: string) {
  const dialog = body().find('[data-test="change-dialog"]')
  await dialog.find('[data-test="amount"] input').setValue(amount)
  await dialog.find('[data-test="reason"] input').setValue(' New cost ')
  await dialog.find('[data-test="change-form"]').trigger('submit')
  await flushPromises()
}

async function addItem(wrapper: Awaited<ReturnType<typeof open>>['wrapper']) {
  wrapper.findAllComponents({ name: 'VSelect' })[0]?.setValue('OIL')
  await wrapper.find('[data-test="name-en"] input').setValue(' Sesame oil ')
  await wrapper.find('[data-test="amount"] input').setValue('250.50')
  await wrapper.find('[data-test="reason"] input').setValue('First')
  await wrapper.find('[data-test="item-form"]').trigger('submit')
  await flushPromises()
}

describe('price list page', () => {
  it('shows each item with its price, in the screen language', async () => {
    const { wrapper } = await open(fakeApi(), '42', 'si')
    const row = wrapper.find('[data-test="item"]').text()
    expect(row).toContain('වායුසමනය කළ කාමරය')
    expect(row).toContain('500.00')
  })

  it('adds an item with its first price', async () => {
    const { wrapper, api } = await open(fakeApi([]))
    await addItem(wrapper)
    expect(api.create).toHaveBeenCalledWith({
      category: 'OIL',
      nameEn: 'Sesame oil',
      nameSi: null,
      nameTa: null,
      price: { amount: 250.5, effectiveFrom: hospitalToday(), reason: 'First' },
    })
    expect(api.list).toHaveBeenCalledTimes(2)
  })

  it('does not send an empty form', async () => {
    const { wrapper, api } = await open(fakeApi([]))
    await wrapper.find('[data-test="item-form"]').trigger('submit')
    expect(api.create).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('This field cannot be blank.')
  })

  it('says a large change is waiting for a second person', async () => {
    const { wrapper, api } = await open()
    await wrapper.find('[data-test="change"]').trigger('click')
    await fillChange('900')
    expect(api.propose).toHaveBeenCalledWith(3, {
      amount: 900,
      effectiveFrom: hospitalToday(),
      reason: 'New cost',
    })
    expect(wrapper.find('[data-test="done"]').text()).toContain('second person')
  })

  it('refuses an amount with three decimals before sending it', async () => {
    const { wrapper, api } = await open()
    await wrapper.find('[data-test="change"]').trigger('click')
    await fillChange('1.005')
    expect(api.propose).not.toHaveBeenCalled()
  })

  it('cannot close the change dialog while it saves', async () => {
    const api = fakeApi([item()], { propose: vi.fn().mockReturnValue(new Promise(() => {})) })
    const { wrapper } = await open(api)
    await wrapper.find('[data-test="change"]').trigger('click')
    await fillChange('510')
    expect(body().find('[data-test="close-change"]').attributes('disabled')).toBeDefined()
  })

  it('says why a change was refused, in the dialog', async () => {
    const api = fakeApi([item()], { propose: vi.fn().mockRejectedValue(conflict) })
    const { wrapper } = await open(api)
    await wrapper.find('[data-test="change"]').trigger('click')
    await fillChange('510')
    expect(body().find('[data-test="change-error"]').text()).toContain('already waiting')
  })

  it('says a name is already used', async () => {
    const api = fakeApi([], { create: vi.fn().mockRejectedValue(conflict) })
    const { wrapper } = await open(api)
    await addItem(wrapper)
    expect(wrapper.find('[data-test="error"]').text()).toContain('already in the category')
  })

  it("shows the server's error under the first price's field", async () => {
    const refused = new ApiRequestError(400, {
      code: 'VALIDATION_FAILED',
      messageKey: 'error.validation',
      fieldErrors: [{ field: 'price.effectiveFrom', messageKey: 'validation.PastDate' }],
      traceId: 't',
    })
    const api = fakeApi([], { create: vi.fn().mockRejectedValue(refused) })
    const { wrapper } = await open(api)
    await addItem(wrapper)
    expect(wrapper.find('[data-test="from"]').text()).toContain(messages.en.validation.PastDate)
  })

  it('lets another person approve a waiting price', async () => {
    const { wrapper, api } = await open(fakeApi([item({ pending: version() })]))
    expect(wrapper.find('[data-test="item"]').text()).toContain('Nimal')
    await wrapper.find('[data-test="approve"]').trigger('click')
    await flushPromises()
    expect(api.approve).toHaveBeenCalledWith(7)
  })

  it('lets the proposer withdraw but not approve', async () => {
    const { wrapper, api } = await open(fakeApi([item({ pending: version() })]), '41')
    expect(wrapper.find('[data-test="approve"]').exists()).toBe(false)
    await wrapper.find('[data-test="reject"]').trigger('click')
    await flushPromises()
    expect(api.reject).toHaveBeenCalledWith(7)
  })

  it('keeps the message when an approval is refused', async () => {
    const api = fakeApi([item({ pending: version() })], {
      approve: vi.fn().mockRejectedValue(conflict),
    })
    const { wrapper } = await open(api)
    await wrapper.find('[data-test="approve"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
  })

  it('shows the history with the old price and who made it', async () => {
    const { wrapper, api } = await open()
    await wrapper.find('[data-test="history"]').trigger('click')
    await flushPromises()
    expect(api.history).toHaveBeenCalledWith(3)
    const row = body().find('[data-test="version"]').text()
    expect(row).toContain('500.00')
    expect(row).toContain('Nimal')
    expect(row).toContain('සංශෝධන')
  })

  it('calls a change its proposer took back withdrawn, not rejected', async () => {
    const own = version({
      status: 'REJECTED',
      decidedBy: '41',
      decidedByName: 'Nimal',
      decidedAt: '2027-01-02T04:00:00Z',
    })
    const { wrapper } = await open(fakeApi([item()], { history: vi.fn().mockResolvedValue([own]) }))
    await wrapper.find('[data-test="history"]').trigger('click')
    await flushPromises()
    expect(body().find('[data-test="version"]').text()).toContain('Withdrawn by Nimal')
  })

  it('cannot save while offline', async () => {
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const { wrapper } = await open()
    expect(wrapper.find('[data-test="offline"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="add"]').attributes('disabled')).toBeDefined()
  })

  it('needs a connection', async () => {
    const { router } = await mountApp('/admin/prices', testUser({ permissions: ['settings.edit'] }))
    expect(router.currentRoute.value.name).toBe('price-list')
    expect(router.currentRoute.value.meta.needsConnection).toBe(true)
  })

  it('is kept from a user without settings.edit', async () => {
    const { router } = await mountApp('/admin/prices', testUser({ permissions: [] }))
    expect(router.currentRoute.value.name).toBe('no-access')
    expect(menuLabels()).not.toContain('Price list')
  })
})

import { DOMWrapper, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError } from '../../core/http/apiError'
import { createAppI18n, messages, type LocaleCode } from '../../core/i18n'
import { menuLabels, mountApp, testUser } from '../../test/mountApp'
import type { SaleOffer, SoldPackage, SoldPackagesApi } from './api'
import SoldPackagesPage from './SoldPackagesPage.vue'

const m = messages.en.packages
const sold = (over: Partial<SoldPackage> = {}): SoldPackage => ({
  id: 9,
  entitlementNo: 'PKS-000009',
  pid: 'TEST-1',
  patientName: 'Test Patient',
  packageNameEn: 'Test package',
  packageNameSi: null,
  packageNameTa: null,
  sessionsTotal: 5,
  sessionsUsed: 3,
  validFrom: '2027-01-01',
  validTo: '2027-01-30',
  state: 'NEARLY_USED',
  charged: true,
  cancellable: false,
  ...over,
})
const offer = (over: Partial<SaleOffer> = {}): SaleOffer => ({
  pid: 'TEST-1',
  patientName: 'Test Patient',
  visits: [{ visitId: 4, visitNo: 'V-TEST-4', visitType: 'PAYING' }],
  packages: [
    {
      id: 6,
      nameEn: 'Test package',
      nameSi: null,
      nameTa: null,
      days: 7,
      sessions: 5,
      priceItemId: 8,
      price: 42000,
      active: true,
      lockVersion: 0,
    },
  ],
  validityDays: 30,
  ...over,
})
const fakeApi = (rows = [sold()], over: Partial<SoldPackagesApi> = {}): SoldPackagesApi => ({
  search: vi.fn().mockResolvedValue({ items: rows, totalPages: 1 }),
  lookup: vi.fn().mockResolvedValue(offer()),
  sell: vi.fn().mockResolvedValue(sold({ sessionsUsed: 0, state: 'ACTIVE' })),
  cancel: vi.fn().mockResolvedValue(undefined),
  ...over,
})
const refusal = (status: number, field?: string) =>
  new ApiRequestError(status, {
    code: 'X',
    messageKey: 'x',
    fieldErrors: field ? [{ field, messageKey: 'validation.NotSet' }] : [],
    traceId: 't',
  })

const SELLER = { permissions: ['package.sell'] }
const ADMIN = {
  permissions: ['package.sell', 'package.cancel'],
  limitedPermissions: ['package.sell'],
}

async function open(api = fakeApi(), user: object = SELLER, locale: LocaleCode = 'en') {
  const pinia = createPinia()
  setActivePinia(pinia)
  const signedIn = testUser(user)
  useAuthStore().$patch({ user: signedIn, permissions: signedIn.permissions })
  const wrapper = mount(SoldPackagesPage, {
    props: { api },
    attachTo: document.body,
    global: { plugins: [pinia, createAppVuetify(), createAppI18n(locale)] },
  })
  await flushPromises()
  return { wrapper, api }
}
const body = () => new DOMWrapper(document.body)
function choose(wrapper: VueWrapper, field: string, value: string | number) {
  wrapper
    .findAllComponents({ name: 'VSelect' })
    .find((found) => found.attributes('data-test') === field)
    ?.setValue(value)
}
async function submit(form: string) {
  await body().find(`[data-test="${form}"]`).trigger('submit')
  await flushPromises()
}
async function findPatient(wrapper: VueWrapper) {
  await wrapper.find('[data-test="sell"]').trigger('click')
  await body().find('[data-test="sale-pid"] input').setValue(' TEST-1 ')
  await submit('find')
}
const confirmDisabled = () =>
  body().find('[data-test="confirm-sell"]').attributes('disabled') !== undefined

afterEach(() => {
  vi.restoreAllMocks()
  window.dispatchEvent(new Event('online'))
  document.body.innerHTML = ''
})

describe('packages of patients', () => {
  it('shows what is used and left, and says a package is nearly used up', async () => {
    const { wrapper } = await open()
    const text = wrapper.find('[data-test="sold-package"]').text()
    for (const part of ['PKS-000009', 'Test Patient (TEST-1)', 'Test package', '3 of 5', '2'])
      expect(text).toContain(part)
    expect(wrapper.find('[data-test="package-state"]').text()).toBe(m.state.NEARLY_USED)
  })

  it('shows the state in the chosen language', async () => {
    const { wrapper } = await open(fakeApi(), SELLER, 'ta')
    expect(wrapper.find('[data-test="package-state"]').text()).toBe(
      messages.ta.packages.state.NEARLY_USED,
    )
  })

  it('searches one patient and one state', async () => {
    const { wrapper, api } = await open()
    expect(api.search).toHaveBeenCalledWith('', null, 0)
    await wrapper.find('[data-test="pid"] input').setValue(' TEST-1 ')
    choose(wrapper, 'state', 'EXPIRED')
    await submit('search')
    expect(api.search).toHaveBeenLastCalledWith('TEST-1', 'EXPIRED', 0)
  })

  it('sells a package at the visit of today, and sends one key for every try', async () => {
    const sell = vi
      .fn()
      .mockRejectedValueOnce(refusal(0))
      .mockResolvedValueOnce(sold({ sessionsUsed: 0 }))
    const { wrapper, api } = await open(fakeApi([], { sell }))
    await findPatient(wrapper)
    expect(api.lookup).toHaveBeenCalledWith('TEST-1')
    expect(body().find('[data-test="sale-patient"]').text()).toContain('Test Patient')
    expect(confirmDisabled()).toBe(true)
    choose(wrapper, 'sale-package', 6)
    await flushPromises()
    await submit('sell-form')
    expect(body().find('[data-test="sell-error"]').exists()).toBe(true)
    await submit('sell-form')
    expect(sell).toHaveBeenCalledTimes(2)
    expect(sell.mock.calls[0]![0]).toMatchObject({ visitId: 4, packageId: 6 })
    expect(sell.mock.calls[1]![0].requestKey).toBe(sell.mock.calls[0]![0].requestKey)
    expect(wrapper.find('[data-test="done"]').text()).toContain('PKS-000009')
    expect(api.search).toHaveBeenLastCalledWith('TEST-1', null, 0)
  })

  it('reads the packages again when a window is closed, because an answer may be lost', async () => {
    const { wrapper, api } = await open()
    await wrapper.find('[data-test="sell"]').trigger('click')
    wrapper.findComponent({ name: 'SellPackageDialog' }).vm.$emit('close')
    await flushPromises()
    expect(api.search).toHaveBeenCalledTimes(2)
  })

  it('does not sell without a visit today, or before the validity is set', async () => {
    const lookup = vi.fn().mockResolvedValue(offer({ visits: [], validityDays: null }))
    const { wrapper, api } = await open(fakeApi([], { lookup }))
    await findPatient(wrapper)
    expect(body().find('[data-test="no-visit"]').exists()).toBe(true)
    expect(body().find('[data-test="no-validity"]').exists()).toBe(true)
    choose(wrapper, 'sale-package', 6)
    await flushPromises()
    await submit('sell-form')
    expect(api.sell).not.toHaveBeenCalled()
  })

  it.each([
    [refusal(400, 'priceItemId'), m.refused.priceItemId],
    [refusal(409), m.alreadySold],
  ])('says why a sale was refused', async (error, text) => {
    const { wrapper } = await open(fakeApi([], { sell: vi.fn().mockRejectedValue(error) }))
    await findPatient(wrapper)
    choose(wrapper, 'sale-package', 6)
    await flushPromises()
    await submit('sell-form')
    expect(body().find('[data-test="sell-error"]').text()).toBe(text)
  })

  it('says when no patient has the number', async () => {
    const lookup = vi.fn().mockRejectedValue(refusal(404))
    const { wrapper } = await open(fakeApi([], { lookup }))
    await findPatient(wrapper)
    expect(body().find('[data-test="sell-error"]').text()).toBe(m.unknownPatient)
  })

  it('cancels an unused package with a reason', async () => {
    const { wrapper, api } = await open(
      fakeApi([sold({ sessionsUsed: 0, cancellable: true })]),
      ADMIN,
    )
    await wrapper.find('[data-test="cancel"]').trigger('click')
    await submit('cancel-form')
    expect(body().find('[data-test="cancel-error"]').text()).toBe(m.reasonNeeded)
    await body().find('[data-test="reason"] textarea').setValue(' Test reason ')
    await submit('cancel-form')
    expect(api.cancel).toHaveBeenCalledWith(9, 'Test reason')
    expect(wrapper.find('[data-test="done"]').text()).toContain('PKS-000009')
  })

  it('says when a package can no longer be cancelled', async () => {
    const cancel = vi.fn().mockRejectedValue(refusal(409))
    const { wrapper } = await open(fakeApi([sold({ cancellable: true })], { cancel }), ADMIN)
    await wrapper.find('[data-test="cancel"]').trigger('click')
    await body().find('[data-test="reason"] textarea').setValue('Test')
    await submit('cancel-form')
    expect(body().find('[data-test="cancel-error"]').text()).toBe(m.cancelRefused)
  })

  it('offers each action only to who may do it, and only when it can be done', async () => {
    const seller = await open(fakeApi([sold({ cancellable: true })]))
    expect(seller.wrapper.find('[data-test="sell"]').exists()).toBe(true)
    expect(seller.wrapper.find('[data-test="cancel"]').exists()).toBe(false)
    const admin = await open(fakeApi([sold()]), ADMIN)
    expect(admin.wrapper.find('[data-test="sell"]').exists()).toBe(false)
    expect(admin.wrapper.find('[data-test="cancel"]').exists()).toBe(false)
  })

  it('cannot sell while offline', async () => {
    const { wrapper } = await open()
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    window.dispatchEvent(new Event('offline'))
    await flushPromises()
    expect(wrapper.find('[data-test="sell"]').attributes('disabled')).toBeDefined()
    expect(wrapper.find('[data-test="offline"]').exists()).toBe(true)
  })

  it('says when the packages cannot be loaded', async () => {
    const { wrapper } = await open(fakeApi([], { search: vi.fn().mockRejectedValue(refusal(500)) }))
    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
  })

  it('opens for a seller, needs a connection, and is kept from others', async () => {
    const seller = await mountApp('/packages', testUser(SELLER))
    expect(seller.router.currentRoute.value.name).toBe('packages')
    expect(seller.router.currentRoute.value.meta.needsConnection).toBe(true)
    document.body.innerHTML = ''
    const nurse = await mountApp('/packages', testUser({ permissions: ['patient.view'] }))
    expect(nurse.router.currentRoute.value.name).toBe('no-access')
    expect(menuLabels()).not.toContain(messages.en.menu.packages)
  })
})

import { DOMWrapper, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError } from '../../core/http/apiError'
import { createAppI18n, messages, type LocaleCode } from '../../core/i18n'
import { menuLabels, mountApp, testUser } from '../../test/mountApp'
import type { PackageCatalogueApi, TreatmentPackage } from './api'
import PackageCataloguePage from './PackageCataloguePage.vue'

const row = (over: Partial<TreatmentPackage> = {}): TreatmentPackage => ({
  id: 5,
  nameEn: 'Test package',
  nameSi: 'පරීක්ෂණ පැකේජය',
  nameTa: null,
  days: 7,
  sessions: 12,
  priceItemId: 8,
  price: 42000,
  active: true,
  lockVersion: 3,
  ...over,
})
const fakeApi = (rows = [row()], over: Partial<PackageCatalogueApi> = {}): PackageCatalogueApi => ({
  list: vi.fn().mockResolvedValue(rows),
  priceItems: vi.fn().mockResolvedValue([
    {
      id: 8,
      category: 'PACKAGE',
      nameEn: 'Package price',
      nameSi: null,
      nameTa: null,
      price: 42000,
      pending: null,
    },
  ]),
  create: vi.fn().mockResolvedValue(undefined),
  change: vi.fn().mockResolvedValue(undefined),
  ...over,
})
const refusal = (status: number, fieldErrors: { field: string; messageKey: string }[] = []) =>
  new ApiRequestError(status, { code: 'X', messageKey: 'x', fieldErrors, traceId: 't' })

async function open(api = fakeApi(), locale: LocaleCode = 'en') {
  const wrapper = mount(PackageCataloguePage, {
    props: { api },
    attachTo: document.body,
    global: { plugins: [createPinia(), createAppVuetify(), createAppI18n(locale)] },
  })
  await flushPromises()
  return { wrapper, api }
}
const dialog = () => new DOMWrapper(document.body).find('[data-test="package-dialog"]')
const type = (field: string, text: string) =>
  dialog().find(`[data-test="${field}"] input`).setValue(text)
async function save() {
  await dialog().find('[data-test="package-form"]').trigger('submit')
  await flushPromises()
}
async function fillNew(wrapper: VueWrapper) {
  await wrapper.find('[data-test="add"]').trigger('click')
  await type('name-en', ' New package ')
  await type('days', '14')
  await type('sessions', '10')
  wrapper.findComponent({ name: 'VSelect' }).setValue(8)
  await flushPromises()
}

afterEach(() => {
  vi.restoreAllMocks()
  window.dispatchEvent(new Event('online'))
  document.body.innerHTML = ''
})

describe('package catalogue', () => {
  it('lists each package with its days, sessions and price today, in the chosen language', async () => {
    const { wrapper } = await open(fakeApi(), 'si')
    const text = wrapper.find('[data-test="package"]').text()
    for (const part of ['පරීක්ෂණ පැකේජය', '7', '12', '42,000.00']) expect(text).toContain(part)
  })

  it('adds a package', async () => {
    const { wrapper, api } = await open()
    await fillNew(wrapper)
    await save()
    expect(api.create).toHaveBeenCalledWith({
      nameEn: 'New package',
      nameSi: null,
      nameTa: null,
      days: 14,
      sessions: 10,
      priceItemId: 8,
      active: true,
    })
    expect(wrapper.find('[data-test="done"]').exists()).toBe(true)
  })

  it.each([
    ['days', '0'],
    ['days', '366'],
    ['sessions', '0'],
    ['sessions', '1.5'],
    ['sessions', ''],
  ])('refuses %s of "%s" before sending it', async (field, text) => {
    const { wrapper, api } = await open()
    await fillNew(wrapper)
    await type(field, text)
    await save()
    expect(api.create).not.toHaveBeenCalled()
    expect(dialog().find(`[data-test="${field}"] .v-messages__message`).exists()).toBe(true)
  })

  it('changes a package with the version it was read at, and can take it off sale', async () => {
    const { wrapper, api } = await open()
    await wrapper.find('[data-test="edit"]').trigger('click')
    await dialog().find('[data-test="active"] input').setValue(false)
    await save()
    expect(api.change).toHaveBeenCalledWith(5, expect.objectContaining({ active: false }), 3)
  })

  it('says a name is already used, and shows an error of the server under its field', async () => {
    const create = vi
      .fn()
      .mockRejectedValueOnce(refusal(409))
      .mockRejectedValueOnce(
        refusal(400, [{ field: 'priceItemId', messageKey: 'validation.Unknown' }]),
      )
    const { wrapper } = await open(fakeApi([], { create }))
    await fillNew(wrapper)
    await save()
    expect(dialog().find('[data-test="form-error"]').text()).toBe(
      messages.en.packageCatalogue.conflict.name,
    )
    await save()
    expect(dialog().find('[data-test="price-item"]').text()).toContain(
      messages.en.validation.Unknown,
    )
  })

  it('says when there is no price item, and when the packages cannot be loaded', async () => {
    const empty = await open(fakeApi([], { priceItems: vi.fn().mockResolvedValue([]) }))
    expect(empty.wrapper.find('[data-test="no-price-items"]').exists()).toBe(true)
    const failed = await open(fakeApi([], { list: vi.fn().mockRejectedValue(refusal(500)) }))
    expect(failed.wrapper.find('[data-test="error"]').exists()).toBe(true)
  })

  it('cannot save while offline', async () => {
    const { wrapper, api } = await open()
    await fillNew(wrapper)
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    window.dispatchEvent(new Event('offline'))
    await flushPromises()
    await save()
    expect(api.create).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="offline"]').exists()).toBe(true)
  })

  it('opens for an admin, needs a connection, and is kept from a seller', async () => {
    const admin = await mountApp('/admin/packages', testUser({ permissions: ['settings.edit'] }))
    expect(admin.router.currentRoute.value.name).toBe('package-catalogue')
    expect(admin.router.currentRoute.value.meta.needsConnection).toBe(true)
    document.body.innerHTML = ''
    const seller = await mountApp('/admin/packages', testUser({ permissions: ['package.sell'] }))
    expect(seller.router.currentRoute.value.name).toBe('no-access')
    expect(menuLabels()).not.toContain(messages.en.menu.packageCatalogue)
  })
})

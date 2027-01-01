import { DOMWrapper, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError } from '../../core/http/apiError'
import { createAppI18n, messages, type LocaleCode } from '../../core/i18n'
import { menuLabels, mountApp, testUser } from '../../test/mountApp'
import type { PriceItem } from '../price-list/api'
import type { ReferenceDataApi } from '../reference-data/api'
import type { TherapiesApi, Therapy } from './api'
import TherapiesPage from './TherapiesPage.vue'

const therapy = (over: Partial<Therapy> = {}): Therapy => ({
  id: 5,
  nameEn: 'Test therapy',
  nameSi: 'පරීක්ෂණ ප්‍රතිකාරය',
  nameTa: null,
  durationMinutes: 60,
  roomType: 'ROOM_A',
  staffCount: 2,
  priceItemId: 8,
  price: 1500,
  defaultOil: 'OIL_A',
  defaultTemperatureC: 40.5,
  usesHeat: true,
  active: true,
  lockVersion: 3,
  ...over,
})
const priceItem: PriceItem = {
  id: 8,
  category: 'THERAPY',
  nameEn: 'Therapy price',
  nameSi: null,
  nameTa: null,
  price: 1500,
  pending: null,
}
const fakeApi = (rows = [therapy()], over: Partial<TherapiesApi> = {}): TherapiesApi => ({
  list: vi.fn().mockResolvedValue(rows),
  priceItems: vi.fn().mockResolvedValue([priceItem]),
  create: vi.fn().mockResolvedValue(undefined),
  change: vi.fn().mockResolvedValue(undefined),
  ...over,
})
const option = (code: string, en: string) => ({
  code,
  labels: { en, si: null, ta: null },
  sortOrder: 1,
  active: true,
})
const fakeRefApi = (rooms = [option('ROOM_A', 'Room type A')]) =>
  ({
    getList: vi.fn((key: string) =>
      Promise.resolve({
        key,
        name: key,
        items: key === 'therapy_room_type' ? rooms : [option('OIL_A', 'Oil A')],
      }),
    ),
  }) as unknown as ReferenceDataApi
const refusal = (status: number, fieldErrors: { field: string; messageKey: string }[] = []) =>
  new ApiRequestError(status, { code: 'X', messageKey: 'x', fieldErrors, traceId: 't' })

async function open(api = fakeApi(), refApi = fakeRefApi(), locale: LocaleCode = 'en') {
  const pinia = createPinia()
  setActivePinia(pinia)
  const wrapper = mount(TherapiesPage, {
    props: { api, refApi },
    attachTo: document.body,
    global: { plugins: [pinia, createAppVuetify(), createAppI18n(locale)] },
  })
  await flushPromises()
  return { wrapper, api }
}

const dialog = () => new DOMWrapper(document.body).find('[data-test="therapy-dialog"]')
const type = (field: string, text: string) =>
  dialog().find(`[data-test="${field}"] input`).setValue(text)
function choose(wrapper: VueWrapper, field: string, value: string | number) {
  const select = wrapper
    .findAllComponents({ name: 'VSelect' })
    .find((found) => found.attributes('data-test') === field)
  select?.setValue(value)
}
async function save() {
  await dialog().find('[data-test="therapy-form"]').trigger('submit')
  await flushPromises()
}
async function fillNew(wrapper: VueWrapper) {
  await wrapper.find('[data-test="add"]').trigger('click')
  await type('name-en', ' Warm therapy ')
  await type('minutes', '45')
  await type('staff', '1')
  choose(wrapper, 'room-type', 'ROOM_A')
  choose(wrapper, 'price-item', 8)
  await flushPromises()
}
function goOffline() {
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
  window.dispatchEvent(new Event('offline'))
}

afterEach(() => {
  vi.restoreAllMocks()
  window.dispatchEvent(new Event('online'))
  document.body.innerHTML = ''
})

describe('therapy catalogue', () => {
  it('lists each therapy with its time, room type, staff, defaults and price today', async () => {
    const { wrapper } = await open()
    const row = wrapper.find('[data-test="therapy"]').text()
    for (const text of ['Test therapy', '60', 'Room type A', '2', 'Oil A', '40.5', '1,500.00'])
      expect(row).toContain(text)
  })

  it('shows the name in the chosen language', async () => {
    const { wrapper } = await open(fakeApi(), fakeRefApi(), 'si')
    expect(wrapper.find('[data-test="therapy"]').text()).toContain('පරීක්ෂණ ප්‍රතිකාරය')
  })

  it('adds a therapy, with the optional defaults left empty', async () => {
    const { wrapper, api } = await open()
    await fillNew(wrapper)
    await save()
    expect(api.create).toHaveBeenCalledWith({
      nameEn: 'Warm therapy',
      nameSi: null,
      nameTa: null,
      durationMinutes: 45,
      roomType: 'ROOM_A',
      staffCount: 1,
      priceItemId: 8,
      defaultOil: null,
      defaultTemperatureC: null,
      usesHeat: false,
      active: true,
    })
    expect(wrapper.find('[data-test="done"]').exists()).toBe(true)
    expect(api.list).toHaveBeenCalledTimes(2)
  })

  it.each([
    ['minutes', '9'],
    ['minutes', '181'],
    ['minutes', '1.5'],
    ['staff', '0'],
    ['staff', '5'],
    ['temperature', '0'],
    ['temperature', '101'],
    ['temperature', '40.55'],
  ])('refuses %s of %s before sending it', async (field, text) => {
    const { wrapper, api } = await open()
    await fillNew(wrapper)
    await type(field, text)
    await save()
    expect(api.create).not.toHaveBeenCalled()
    expect(dialog().find(`[data-test="${field}"] .v-messages__message`).exists()).toBe(true)
  })

  it('asks for every required field', async () => {
    const { wrapper, api } = await open()
    await wrapper.find('[data-test="add"]').trigger('click')
    await save()
    expect(api.create).not.toHaveBeenCalled()
    for (const field of ['name-en', 'minutes', 'room-type', 'staff', 'price-item'])
      expect(dialog().find(`[data-test="${field}"]`).text()).toContain(
        messages.en.validation.NotBlank,
      )
  })

  it('changes a therapy with the version it was read at, and can make it inactive', async () => {
    const { wrapper, api } = await open()
    await wrapper.find('[data-test="edit"]').trigger('click')
    await type('minutes', '90')
    await dialog().find('[data-test="active"] input').setValue(false)
    await save()
    expect(api.change).toHaveBeenCalledWith(
      5,
      {
        nameEn: 'Test therapy',
        nameSi: 'පරීක්ෂණ ප්‍රතිකාරය',
        nameTa: null,
        durationMinutes: 90,
        roomType: 'ROOM_A',
        staffCount: 2,
        priceItemId: 8,
        defaultOil: 'OIL_A',
        defaultTemperatureC: 40.5,
        usesHeat: true,
        active: false,
      },
      3,
    )
  })

  it('keeps a retired room type and oil of a therapy that has them', async () => {
    const { wrapper, api } = await open(
      fakeApi([therapy({ roomType: 'OLD_ROOM', defaultOil: 'OLD_OIL' })]),
    )
    await wrapper.find('[data-test="edit"]').trigger('click')
    await save()
    expect(api.change).toHaveBeenCalledWith(
      5,
      expect.objectContaining({ roomType: 'OLD_ROOM', defaultOil: 'OLD_OIL' }),
      3,
    )
  })

  it('says a new name is already used, and keeps the form open', async () => {
    const { wrapper } = await open(fakeApi([], { create: vi.fn().mockRejectedValue(refusal(409)) }))
    await fillNew(wrapper)
    await save()
    expect(dialog().find('[data-test="form-error"]').text()).toBe(
      messages.en.therapies.conflict.name,
    )
  })

  it('says a change may clash with a name or with somebody else', async () => {
    const { wrapper } = await open(
      fakeApi(undefined, { change: vi.fn().mockRejectedValue(refusal(409)) }),
    )
    await wrapper.find('[data-test="edit"]').trigger('click')
    await save()
    expect(dialog().find('[data-test="form-error"]').text()).toBe(
      messages.en.therapies.conflict.change,
    )
  })

  it("shows the server's error under its field", async () => {
    const error = refusal(400, [{ field: 'roomType', messageKey: 'validation.Unknown' }])
    const { wrapper } = await open(fakeApi([], { create: vi.fn().mockRejectedValue(error) }))
    await fillNew(wrapper)
    await save()
    expect(dialog().find('[data-test="room-type"]').text()).toContain(
      messages.en.validation.Unknown,
    )
  })

  it('says what must be set up first when a list is empty', async () => {
    const { wrapper } = await open(
      fakeApi([], { priceItems: vi.fn().mockResolvedValue([]) }),
      fakeRefApi([]),
    )
    expect(wrapper.find('[data-test="no-room-types"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="no-price-items"]').exists()).toBe(true)
  })

  it('says when a list cannot be loaded, and tries it again', async () => {
    const refApi = fakeRefApi()
    vi.mocked(refApi.getList).mockRejectedValueOnce(refusal(500))
    const { wrapper } = await open(fakeApi(), refApi)
    expect(wrapper.find('[data-test="lists-failed"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="no-room-types"]').exists()).toBe(false)
    await wrapper.find('[data-test="retry-lists"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="lists-failed"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="therapy"]').text()).toContain('Room type A')
  })

  it('says when the catalogue cannot be loaded', async () => {
    const { wrapper } = await open(fakeApi([], { list: vi.fn().mockRejectedValue(refusal(500)) }))
    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
  })

  it('cannot save while offline', async () => {
    const { wrapper, api } = await open()
    await fillNew(wrapper)
    goOffline()
    await flushPromises()
    await save()
    expect(api.create).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="offline"]').exists()).toBe(true)
  })
})

describe('therapy catalogue route', () => {
  it('needs a connection', async () => {
    const admin = testUser({ permissions: ['settings.edit'] })
    const { router } = await mountApp('/admin/therapies', admin)
    expect(router.currentRoute.value.name).toBe('therapies')
    expect(router.currentRoute.value.meta.needsConnection).toBe(true)
  })

  it('is kept from a user without settings.edit', async () => {
    const therapist = testUser({ permissions: ['therapy.session.record'] })
    const { router } = await mountApp('/admin/therapies', therapist)
    expect(router.currentRoute.value.name).toBe('no-access')
    expect(menuLabels()).not.toContain(messages.en.menu.therapies)
  })
})

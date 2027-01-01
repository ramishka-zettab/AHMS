import { DOMWrapper, flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError } from '../../core/http/apiError'
import { createAppI18n, messages, type LocaleCode } from '../../core/i18n'
import { mountApp, testUser } from '../../test/mountApp'
import type { SetupWard } from './api'
import WardSetupPage from './WardSetupPage.vue'

const en = messages.en
const bed = (id: number, over: object = {}) => ({
  id,
  bedNo: '1',
  state: 'FREE',
  reason: null,
  mark: `mark-${id}`,
  active: true,
  version: 0,
  ...over,
})
const WARDS = [
  {
    id: 1,
    code: 'PAY',
    name: 'Test paying ward',
    wardType: 'PAYING',
    sexCode: null,
    active: true,
    version: 2,
    rooms: [
      { id: 12, roomNo: '10', airConditioned: true, active: true, version: 0, beds: [bed(22)] },
      {
        id: 11,
        roomNo: '9',
        airConditioned: false,
        active: true,
        version: 3,
        beds: [bed(21, { state: 'OCCUPIED' })],
      },
    ],
  },
  {
    id: 2,
    code: 'SHARED',
    name: 'Test shared ward',
    wardType: 'NON_PAYING',
    sexCode: 'FEMALE',
    active: false,
    version: 0,
    rooms: [
      {
        id: 13,
        roomNo: 'Hall',
        airConditioned: false,
        active: true,
        version: 0,
        beds: [bed(23, { bedNo: 'K1', state: 'BLOCKED', reason: 'Broken frame', version: 4 })],
      },
    ],
  },
] as SetupWard[]

const refusal = (status: number, field?: string, code?: string) =>
  new ApiRequestError(status, {
    code: 'X',
    messageKey: 'x',
    fieldErrors: field ? [{ field, messageKey: `validation.${code}` }] : [],
    traceId: 't',
  })
const fakeApi = (over: object = {}) => ({
  wards: vi.fn().mockResolvedValue(WARDS),
  addWard: vi.fn().mockResolvedValue(undefined),
  changeWard: vi.fn().mockResolvedValue(undefined),
  addRoom: vi.fn().mockResolvedValue(undefined),
  changeRoom: vi.fn().mockResolvedValue(undefined),
  addBed: vi.fn().mockResolvedValue(undefined),
  changeBed: vi.fn().mockResolvedValue(undefined),
  setUpState: vi.fn().mockResolvedValue(undefined),
  ...over,
})
const body = () => new DOMWrapper(document.body)
const find = (test: string) => body().find(`[data-test="${test}"]`)

async function open(api = fakeApi(), locale: LocaleCode = 'en') {
  const refApi = {
    getList: vi.fn().mockResolvedValue({
      key: 'gender',
      name: 'gender',
      items: [
        {
          code: 'FEMALE',
          labels: { en: 'Female', si: 'ස්ත්‍රී', ta: null },
          sortOrder: 1,
          active: true,
        },
      ],
    }),
  }
  const wrapper = mount(WardSetupPage, {
    props: { api, refApi } as never,
    global: { plugins: [createPinia(), createAppVuetify(), createAppI18n(locale)] },
    attachTo: document.body,
  })
  await flushPromises()
  return { wrapper, api }
}
async function click(test: string, index = 0) {
  await body().findAll(`[data-test="${test}"]`)[index]!.trigger('click')
  await flushPromises()
}
const type = (test: string, value: string) => find(test).find('input').setValue(value)
async function submit(test = 'form') {
  await find(test).trigger('submit')
  await flushPromises()
}
async function connect(online: boolean) {
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(online)
  window.dispatchEvent(new Event(online ? 'online' : 'offline'))
  await flushPromises()
}

describe('ward setup', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    window.dispatchEvent(new Event('online'))
    document.body.innerHTML = ''
  })

  it('lists wards, rooms in number order and beds, without a rate', async () => {
    const { wrapper } = await open()
    const rooms = wrapper.findAll('[data-test="room"]').map((room) => room.text())
    expect(rooms[0]).toContain('9')
    expect(rooms[0]).toContain(en.beds.state.OCCUPIED)
    expect(rooms[1]).toContain('10')
    expect(rooms[1]).toContain(en.beds.ac)
    expect(rooms[2]).toContain('K1')
    expect(rooms[2]).toContain('Broken frame')
    expect(wrapper.findAll('[data-test="ward"]')[1]!.text()).toContain('Female')
    expect(wrapper.findAll('[data-test="ward"]')[1]!.text()).toContain(en.therapyRooms.inactive)
    // A paying room has its one bed already.
    expect(wrapper.findAll('[data-test="add-bed"]')).toHaveLength(1)
  })

  it('adds a ward, and shows what the server refuses', async () => {
    const addWard = vi
      .fn()
      .mockRejectedValueOnce(refusal(400, 'name', 'NameTaken'))
      .mockResolvedValueOnce(undefined)
    const { api } = await open(fakeApi({ addWard }))
    await click('add-ward')
    await type('name', ' New ward ')
    await type('code', 'new_1')
    await submit()
    expect(find('name').text()).toContain(en.validation.NameTaken)
    await submit()
    expect(addWard).toHaveBeenLastCalledWith({
      code: 'NEW_1',
      name: 'New ward',
      wardType: 'PAYING',
      sexCode: null,
      active: true,
    })
    expect(api.wards).toHaveBeenCalledTimes(2)
  })

  it('changes a ward at the version read, but not its code or kind', async () => {
    const { api } = await open()
    await click('change-ward')
    expect(find('code').find('input').attributes('disabled')).toBeDefined()
    expect(find('kind').find('input').attributes('disabled')).toBeDefined()
    await type('name', 'Renamed')
    await submit()
    expect(api.changeWard.mock.calls[0]).toEqual([
      1,
      { code: 'PAY', name: 'Renamed', wardType: 'PAYING', sexCode: null, active: true },
      2,
    ])
  })

  it('adds and changes rooms and beds', async () => {
    const changeRoom = vi.fn().mockRejectedValue(refusal(400, 'active', 'Occupied'))
    const { api } = await open(fakeApi({ changeRoom }))
    await click('add-room')
    await type('number', ' 11 ')
    await find('ac').find('input').setValue(true)
    await submit()
    expect(api.addRoom).toHaveBeenCalledWith(1, {
      roomNo: '11',
      airConditioned: true,
      active: true,
    })
    await click('add-bed')
    await type('number', 'K2')
    await submit()
    expect(api.addBed).toHaveBeenCalledWith(13, { bedNo: 'K2', active: true })
    await click('change-bed')
    await type('number', 'K3')
    await submit()
    expect(api.changeBed).toHaveBeenCalledWith(23, { bedNo: 'K3', active: true }, 4)
    await click('change-room')
    await find('active').find('input').setValue(false)
    await submit()
    expect(changeRoom).toHaveBeenCalledWith(
      11,
      { roomNo: '9', airConditioned: false, active: false },
      3,
    )
    expect(find('active').text()).toContain(en.validation.Occupied)
  })

  it('blocks and unblocks a bed only with a reason', async () => {
    const setUpState = vi.fn().mockResolvedValueOnce(undefined).mockRejectedValueOnce(refusal(409))
    const { api } = await open(fakeApi({ setUpState }))
    // The occupied bed has no button, so the first is the one of room 10.
    await click('state')
    await submit('bed-form')
    expect(find('reason').text()).toContain(en.validation.NotBlank)
    expect(setUpState).not.toHaveBeenCalled()
    await type('reason', ' Repair ')
    await submit('bed-form')
    expect(setUpState).toHaveBeenCalledWith(22, {
      from: 'FREE',
      to: 'BLOCKED',
      reason: 'Repair',
      seen: 'mark-22',
      mark: expect.any(String),
    })
    expect(find('bed-dialog').exists()).toBe(false)
    await click('state', 1)
    await type('reason', 'Repaired')
    await submit('bed-form')
    expect(setUpState).toHaveBeenLastCalledWith(23, {
      from: 'BLOCKED',
      to: 'FREE',
      reason: 'Repaired',
      seen: 'mark-23',
      mark: expect.any(String),
    })
    expect(find('bed-error').text()).toBe(en.beds.changed)
    expect(api.wards).toHaveBeenCalledTimes(2)
    await click('close')
    expect(api.wards).toHaveBeenCalledTimes(3)
  })

  it('reads the wards again after a change clashed, and says when a bed cannot be changed now', async () => {
    const { api } = await open(fakeApi({ changeWard: vi.fn().mockRejectedValue(refusal(409)) }))
    await click('change-ward')
    await submit()
    await click('close-form')
    expect(api.wards).toHaveBeenCalledTimes(2)
    await click('state')
    await type('reason', 'Repair')
    await connect(false)
    await submit('bed-form')
    expect(find('bed-error').text()).toBe(en.offline.blocked.NEEDS_CONNECTION)
    expect(api.setUpState).not.toHaveBeenCalled()
  })

  it('saves nothing while offline and keeps what was typed', async () => {
    const { api } = await open()
    await click('add-ward')
    await type('name', 'Kept')
    await connect(false)
    await submit()
    expect(api.addWard).not.toHaveBeenCalled()
    expect((find('name').find('input').element as HTMLInputElement).value).toBe('Kept')
  })

  it.each(['si', 'ta'] as const)('has its texts in %s', async (locale) => {
    const { wrapper } = await open(fakeApi(), locale)
    expect(wrapper.find('h1').text()).toBe(messages[locale].wardSetup.title)
    expect(wrapper.text()).not.toMatch(/wardSetup\.|beds\./)
  })
})

it.each([
  ['/admin/wards', 'settings.edit', true],
  ['/beds', 'bed.allocate', false],
])('%s opens with %s only', async (path, key, needsConnection) => {
  const allowed = await mountApp(path, testUser({ permissions: [key] }))
  expect(allowed.router.currentRoute.value.path).toBe(path)
  expect(allowed.router.currentRoute.value.meta.needsConnection).toBe(needsConnection)
  document.body.innerHTML = ''
  const other = await mountApp(path, testUser({ permissions: ['patient.view'] }))
  expect(other.router.currentRoute.value.name).toBe('no-access')
})

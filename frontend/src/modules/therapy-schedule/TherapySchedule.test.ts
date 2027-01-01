import { DOMWrapper, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Component } from 'vue'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError } from '../../core/http/apiError'
import { createAppI18n, messages, type LocaleCode } from '../../core/i18n'
import { mountApp, testUser } from '../../test/mountApp'
import type { ReferenceDataApi } from '../reference-data/api'
import type { PatientPlans } from '../treatment-plans/api'
import type { MySession, ScheduleDay, Session, TherapyScheduleApi } from './api'
import MySessionsPage from './MySessionsPage.vue'
import { cellOf, columns, plusDays, rowsOf } from './schedule'
import TherapistsPage from './TherapistsPage.vue'
import TherapyRoomsPage from './TherapyRoomsPage.vue'
import TherapySchedulePage from './TherapySchedulePage.vue'

const en = messages.en
const names = { therapyNameEn: 'Test therapy', therapyNameSi: 'පරීක්ෂණය', therapyNameTa: null }
const session = (over: Partial<Session> = {}): Session => ({
  ...names,
  id: 1,
  pid: 'TEST-1',
  patientName: 'Test Patient',
  therapyId: 5,
  roomId: 10,
  therapistIds: [20],
  time: '08:00:00',
  endsAt: '09:00:00',
  freeFrom: '09:15:00',
  status: 'SCHEDULED',
  reasonCode: null,
  ...over,
})
const day = (over: Partial<ScheduleDay> = {}): ScheduleDay => ({
  date: '2099-01-04',
  slotTimes: ['08:00:00', '09:00:00', '10:00:00'],
  bufferMinutes: 15,
  sameSexRule: true,
  rooms: [
    { id: 10, name: 'Room A', roomType: 'OIL', active: true, version: 0 },
    { id: 11, name: 'Room B', roomType: 'STEAM', active: true, version: 0 },
    { id: 12, name: 'Room C', roomType: 'OIL', active: false, version: 0 },
  ],
  therapists: [
    { id: 20, name: 'Therapist F', genderCode: 'FEMALE', active: true },
    { id: 21, name: 'Therapist M', genderCode: 'MALE', active: true },
  ],
  sessions: [session()],
  ...over,
})
const patient: PatientPlans = {
  pid: 'TEST-2',
  patientName: 'Second Patient',
  sexCode: 'FEMALE',
  admissionNo: null,
  packages: [],
  therapies: [
    {
      id: 5,
      nameEn: 'Test therapy',
      nameSi: null,
      nameTa: null,
      durationMinutes: 60,
      roomType: 'OIL',
      staffCount: 1,
    },
  ],
  plans: [
    {
      id: 7,
      admissionNo: null,
      versions: [
        {
          version: 1,
          startDate: '2099-01-04',
          entitlementId: null,
          createdAt: '2099-01-01T04:00:00Z',
          lines: [
            {
              ...names,
              id: 70,
              therapyId: 5,
              fromDay: 1,
              toDay: 3,
              frequency: 'DAILY',
              time: '08:00',
            },
          ],
        },
      ],
      comparison: { plannedDays: 3, separateDays: 3, days: [] },
    },
  ],
}
const mine = (over: Partial<MySession> = {}): MySession => ({
  ...names,
  id: 1,
  pid: 'TEST-1',
  patientName: 'Test Patient',
  sexCode: 'FEMALE',
  age: 40,
  allergyStatus: 'RECORDED',
  allergies: [{ substance: 'Test oil', allergyTypeCode: null, severityCode: null, reaction: null }],
  roomName: 'Room A',
  time: '08:00:00',
  endsAt: '09:00:00',
  status: 'SCHEDULED',
  reasonCode: null,
  sessionsLeft: 3,
  usesHeat: false,
  ruleMissed: null,
  ...over,
})
const fakeApi = (over: Partial<TherapyScheduleApi> = {}): TherapyScheduleApi => ({
  day: vi.fn().mockResolvedValue(day()),
  patient: vi.fn().mockResolvedValue(patient),
  book: vi.fn().mockResolvedValue(undefined),
  leave: vi.fn().mockResolvedValue(undefined),
  mine: vi.fn().mockResolvedValue([mine()]),
  start: vi.fn().mockResolvedValue(undefined),
  end: vi.fn().mockResolvedValue(undefined),
  rooms: vi.fn().mockResolvedValue(day().rooms),
  addRoom: vi.fn().mockResolvedValue(undefined),
  changeRoom: vi.fn().mockResolvedValue(undefined),
  therapists: vi
    .fn()
    .mockResolvedValue([
      { id: 20, userId: 1, name: 'Therapist F', genderCode: 'FEMALE', active: true, version: 4 },
    ]),
  accounts: vi.fn().mockResolvedValue([{ id: 2, name: 'New Therapist' }]),
  addTherapist: vi.fn().mockResolvedValue(undefined),
  changeTherapist: vi.fn().mockResolvedValue(undefined),
  ...over,
})
const refusal = (status: number, field?: string, code?: string) =>
  new ApiRequestError(status, {
    code: 'X',
    messageKey: 'x',
    fieldErrors: field ? [{ field, messageKey: `validation.${code}` }] : [],
    traceId: 't',
  })
const refApi = {
  getList: async (key: string) => ({
    key,
    name: key,
    items: ['OTHER', 'FEMALE', 'OIL'].map((code, i) => ({
      code,
      labels: { en: `${key} ${code}`, si: null, ta: null },
      sortOrder: i,
      active: true,
    })),
  }),
} as unknown as ReferenceDataApi

const body = () => new DOMWrapper(document.body)
const find = (test: string) => body().find(`[data-test="${test}"]`)
async function open(page: Component, api = fakeApi(), locale: LocaleCode = 'en') {
  const wrapper = mount(page, {
    props: { api, refApi },
    attachTo: document.body,
    global: { plugins: [createPinia(), createAppVuetify(), createAppI18n(locale)] },
  })
  await flushPromises()
  return { wrapper, api }
}
async function choose(wrapper: VueWrapper, field: string, value: unknown) {
  wrapper
    .findAllComponents({ name: 'VSelect' })
    .find((found) => found.attributes('data-test') === field)!
    .setValue(value)
  await flushPromises()
}
const choices = (wrapper: VueWrapper, field: string) =>
  (
    wrapper
      .findAllComponents({ name: 'VSelect' })
      .find((found) => found.attributes('data-test') === field)!
      .props('items') as { value: unknown }[]
  ).map((item) => item.value)
async function submit(test: string) {
  await find(test).trigger('submit')
  await flushPromises()
}
async function click(test: string) {
  await find(test).trigger('click')
  await flushPromises()
}
/** Opens the booking window of Room A at 10:00 and finds the patient. */
async function startBooking(wrapper: VueWrapper) {
  await wrapper.find('[data-test="cell-10-10:00"] [data-test="book"]').trigger('click')
  await body().find('[data-test="book-dialog"] [data-test="pid"] input').setValue(' TEST-2 ')
  await submit('find')
}
async function offline() {
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
  window.dispatchEvent(new Event('offline'))
  await flushPromises()
}

beforeEach(() => sessionStorage.clear())
afterEach(() => {
  vi.restoreAllMocks()
  window.dispatchEvent(new Event('online'))
  document.body.innerHTML = ''
})

describe('the day grid', () => {
  it('holds a room for the session and its buffer, then offers it again', () => {
    expect(cellOf(day(), 'room', 10, '08:00')).toMatchObject({ taken: false, free: false })
    expect(cellOf(day(), 'room', 10, '09:00')).toMatchObject({
      starting: [],
      taken: true,
      free: false,
    })
    expect(cellOf(day(), 'room', 10, '10:00')).toMatchObject({ taken: false, free: true })
    expect(cellOf(day(), 'room', 11, '08:00').free).toBe(true)
    expect(cellOf(day(), 'therapist', 20, '09:00').taken).toBe(true)
  })

  it.each(['CANCELLED', 'NO_SHOW', 'SKIPPED'] as const)(
    'frees the time of a %s session',
    (status) => {
      const shown = day({ sessions: [session({ status })] })
      expect(cellOf(shown, 'room', 10, '08:00')).toMatchObject({ free: true })
      expect(cellOf(shown, 'room', 10, '08:00').starting).toHaveLength(1)
      expect(cellOf(shown, 'room', 10, '09:00').taken).toBe(false)
    },
  )

  it('keeps a retired room and an old start time while a session uses them', () => {
    expect(columns(day(), 'room').map((c) => c.id)).toEqual([10, 11])
    const old = day({ sessions: [session({ roomId: 12, time: '07:30:00' })] })
    expect(columns(old, 'room').map((c) => c.id)).toEqual([10, 11, 12])
    expect(rowsOf(old)).toEqual(['07:30', '08:00', '09:00', '10:00'])
    expect(cellOf(old, 'room', 10, '07:30').free).toBe(false)
  })

  it('steps over the end of a month', () => {
    expect(plusDays('2027-02-28', 1)).toBe('2027-03-01')
    expect(plusDays('2027-01-01', -1)).toBe('2026-12-31')
  })
})

describe('therapy schedule', () => {
  it('shows the day by room and by therapist', async () => {
    const { wrapper } = await open(TherapySchedulePage)
    const heads = () => wrapper.findAll('[data-test="head"]').map((head) => head.text())
    expect(heads()).toEqual(['Room A', 'Room B'])
    const cell = wrapper.find('[data-test="cell-10-08:00"]').text()
    for (const part of ['Test Patient', 'TEST-1', '09:00', en.therapySchedule.status.SCHEDULED])
      expect(cell).toContain(part)
    expect(wrapper.find('[data-test="cell-10-09:00"]').text()).toBe(en.therapySchedule.taken)
    await click('view-therapist')
    expect(heads()).toEqual(['Therapist F', 'Therapist M'])
  })

  it('loads another day', async () => {
    const { api } = await open(TherapySchedulePage)
    const first = vi.mocked(api.day).mock.calls[0]![0]
    await click('next')
    expect(api.day).toHaveBeenLastCalledWith(plusDays(first, 1))
  })

  it('says what is missing when nothing can be booked', async () => {
    const empty = day({ slotTimes: [], rooms: [], therapists: [], sessions: [] })
    const { wrapper } = await open(
      TherapySchedulePage,
      fakeApi({ day: vi.fn().mockResolvedValue(empty) }),
    )
    expect(wrapper.find('[data-test="no-slots"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="no-room"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="book"]').exists()).toBe(false)
  })

  it('offers no booking on a past day', async () => {
    const { wrapper } = await open(TherapySchedulePage)
    expect(wrapper.find('[data-test="book"]').exists()).toBe(true)
    await click('previous')
    expect(wrapper.find('[data-test="book"]').exists()).toBe(false)
  })

  it('books a session from the plan, with fitting rooms and therapists only', async () => {
    const { wrapper, api } = await open(TherapySchedulePage)
    await startBooking(wrapper)
    expect(api.patient).toHaveBeenCalledWith('TEST-2')
    await choose(wrapper, 'plan-line', 70)
    expect(choices(wrapper, 'room')).toEqual([10])
    expect(choices(wrapper, 'therapists')).toEqual([20])
    await choose(wrapper, 'therapists', [20])
    await submit('book-form')
    expect(api.book).toHaveBeenCalledWith({
      pid: 'TEST-2',
      therapyId: 5,
      planLineId: 70,
      roomId: 10,
      therapistIds: [20],
      date: '2099-01-04',
      time: '10:00',
    })
    expect(wrapper.find('[data-test="done"]').text()).toBe(en.therapySchedule.booked)
    expect(api.day).toHaveBeenCalledTimes(2)
  })

  it('lists every therapist while the same-sex rule is off', async () => {
    const api = fakeApi({ day: vi.fn().mockResolvedValue(day({ sameSexRule: false })) })
    const { wrapper } = await open(TherapySchedulePage, api)
    await startBooking(wrapper)
    expect(choices(wrapper, 'therapists')).toEqual([20, 21])
  })

  it('asks for what is missing before sending', async () => {
    const { wrapper, api } = await open(TherapySchedulePage)
    await startBooking(wrapper)
    await submit('book-form')
    expect(api.book).not.toHaveBeenCalled()
    expect(find('book-form').text()).toContain(en.validation.NotBlank)
  })

  it.each([
    ['roomId', 'RoomBusy', 'book-form'],
    ['therapistIds', 'TherapistBusy', 'book-form'],
    ['time', 'PatientBusy', 'time-error'],
  ] as const)('shows a clash of %s where it belongs', async (field, code, where) => {
    const book = vi.fn().mockRejectedValue(refusal(400, field, code))
    const { wrapper } = await open(TherapySchedulePage, fakeApi({ book }))
    await startBooking(wrapper)
    await choose(wrapper, 'therapy', 5)
    await choose(wrapper, 'therapists', [20])
    await submit('book-form')
    expect(find(where).text()).toContain(en.validation[code])
  })

  it('cancels a session with a reason', async () => {
    const { wrapper, api } = await open(TherapySchedulePage)
    await click('session')
    await body().find('[data-test="session-dialog"] form').trigger('submit')
    expect(api.leave).not.toHaveBeenCalled()
    await choose(wrapper, 'reason', 'OTHER')
    await body().find('[data-test="session-dialog"] form').trigger('submit')
    await flushPromises()
    expect(api.leave).toHaveBeenCalledWith(1, 'cancel', 'OTHER')
    expect(wrapper.find('[data-test="done"]').exists()).toBe(true)
  })

  it('marks a no-show, and says when the session is not scheduled any more', async () => {
    const leave = vi.fn().mockRejectedValue(refusal(409))
    const { wrapper } = await open(TherapySchedulePage, fakeApi({ leave }))
    await click('session')
    wrapper.findComponent({ name: 'VRadioGroup' }).setValue('no-show')
    await flushPromises()
    await choose(wrapper, 'reason', 'OTHER')
    await body().find('[data-test="session-dialog"] form').trigger('submit')
    await flushPromises()
    expect(leave).toHaveBeenCalledWith(1, 'no-show', 'OTHER')
    expect(find('session-error').text()).toBe(en.therapySchedule.notScheduled)
  })

  it('shows why a session did not happen, and offers no change of it', async () => {
    const sessions = [session({ status: 'NO_SHOW', reasonCode: 'OTHER' })]
    await open(TherapySchedulePage, fakeApi({ day: vi.fn().mockResolvedValue(day({ sessions })) }))
    await click('session')
    expect(find('status').text()).toContain('session_no_show_reason OTHER')
    expect(find('confirm').exists()).toBe(false)
  })

  it('cannot book while offline', async () => {
    const { wrapper, api } = await open(TherapySchedulePage)
    await startBooking(wrapper)
    await choose(wrapper, 'therapy', 5)
    await choose(wrapper, 'therapists', [20])
    await offline()
    await submit('book-form')
    expect(api.book).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="offline"]').exists()).toBe(true)
  })
})

describe('my sessions', () => {
  it('lists the day with allergies and the sessions left', async () => {
    const { wrapper } = await open(MySessionsPage)
    const text = wrapper.find('[data-test="session"]').text()
    for (const part of ['08:00', 'Room A', 'Test Patient', 'gender FEMALE', 'Test oil'])
      expect(text).toContain(part)
    expect(wrapper.find('[data-test="left"]').text()).toContain('3')
  })

  it('shows no count without a package, and the therapy in the chosen language', async () => {
    const api = fakeApi({ mine: vi.fn().mockResolvedValue([mine({ sessionsLeft: null })]) })
    const { wrapper } = await open(MySessionsPage, api, 'si')
    expect(wrapper.find('[data-test="left"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="session"]').text()).toContain('පරීක්ෂණය')
  })

  it('says when there are none, and when it is offline', async () => {
    const { wrapper } = await open(MySessionsPage, fakeApi({ mine: vi.fn().mockResolvedValue([]) }))
    expect(wrapper.find('[data-test="empty"]').exists()).toBe(true)
    await offline()
    expect(wrapper.find('[data-test="offline"]').exists()).toBe(true)
  })

  const pressure = async (upper: string, lower: string) => {
    await body().find('[data-test="systolic"] input').setValue(upper)
    await body().find('[data-test="diastolic"] input').setValue(lower)
  }
  const tickAll = async () => {
    for (const code of ['OTHER', 'FEMALE', 'OIL'])
      await body().find(`[data-test="check-${code}"] input`).setValue(true)
  }

  it('starts a session once every check is ticked and the blood pressure is given', async () => {
    const { api } = await open(MySessionsPage)
    await click('record-1')
    await submit('record-form')
    expect(find('checks-error').text()).toBe(en.validation.PreCheckMissing)
    expect(find('systolic').text()).toContain(en.validation.Range)
    await tickAll()
    await pressure('80', '80')
    await submit('record-form')
    expect(find('diastolic').text()).toContain(en.validation.BpOrder)
    expect(api.start).not.toHaveBeenCalled()
    await pressure(' 120 ', '80')
    await submit('record-form')
    expect(api.start).toHaveBeenCalledWith(1, {
      systolic: 120,
      diastolic: 80,
      preChecks: ['OTHER', 'FEMALE', 'OIL'],
    })
    expect(find('sent').exists()).toBe(true)
    expect(api.mine).toHaveBeenCalledTimes(2)
  })

  it('tells the therapist to ask the doctor when the server blocks a heat therapy', async () => {
    const start = vi.fn().mockRejectedValue(refusal(400, 'systolic', 'BpOutsideWindow'))
    await open(
      MySessionsPage,
      fakeApi({ start, mine: vi.fn().mockResolvedValue([mine({ usesHeat: true })]) }),
    )
    await click('record-1')
    expect(find('heat').exists()).toBe(true)
    await tickAll()
    await pressure('180', '80')
    await submit('record-form')
    expect(find('systolic').text()).toContain(en.validation.BpOutsideWindow)
    expect(find('record-dialog').exists()).toBe(true)
  })

  it('skips a session before it starts, with a reason', async () => {
    const { wrapper, api } = await open(MySessionsPage)
    await click('record-1')
    await click('skip')
    expect(find('outcome-DONE').exists()).toBe(false)
    await submit('record-form')
    expect(api.end).not.toHaveBeenCalled()
    await choose(wrapper, 'reason', 'OTHER')
    await submit('record-form')
    expect(api.end).toHaveBeenCalledWith(1, {
      outcome: 'SKIPPED',
      reasonCode: 'OTHER',
      from: 'SCHEDULED',
    })
  })

  it('ends a running session in full, or in part with a reason', async () => {
    const running = () =>
      fakeApi({ mine: vi.fn().mockResolvedValue([mine({ status: 'IN_PROGRESS' })]) })
    const full = await open(MySessionsPage, running())
    await click('record-1')
    expect(find('reason').exists()).toBe(false)
    await submit('record-form')
    expect(full.api.end).toHaveBeenCalledWith(1, {
      outcome: 'DONE',
      reasonCode: null,
      from: 'IN_PROGRESS',
    })
    full.wrapper.unmount()

    const part = await open(MySessionsPage, running())
    await click('record-1')
    await body().find('[data-test="outcome-PARTIAL"] input').setValue(true)
    await submit('record-form')
    expect(part.api.end).not.toHaveBeenCalled()
    await choose(part.wrapper, 'reason', 'OTHER')
    await submit('record-form')
    expect(part.api.end).toHaveBeenCalledWith(1, {
      outcome: 'PARTIAL',
      reasonCode: 'OTHER',
      from: 'IN_PROGRESS',
    })
  })

  it('words a changed session and a missing price', async () => {
    const end = vi
      .fn()
      .mockRejectedValueOnce(refusal(409))
      .mockRejectedValueOnce(refusal(400, 'priceItemId', 'NoPrice'))
    await open(
      MySessionsPage,
      fakeApi({ end, mine: vi.fn().mockResolvedValue([mine({ status: 'IN_PROGRESS' })]) }),
    )
    await click('record-1')
    await submit('record-form')
    expect(find('record-error').text()).toContain(en.mySessions.changed)
    await submit('record-form')
    expect(find('record-error').text()).toContain(en.validation.NoPrice)
  })

  it('offers no record of a finished session or of another day, and warns about a missed rule', async () => {
    const list = [mine({ status: 'DONE', ruleMissed: 'BP_OUTSIDE_WINDOW' }), mine({ id: 2 })]
    const { wrapper } = await open(
      MySessionsPage,
      fakeApi({ mine: vi.fn().mockResolvedValue(list) }),
    )
    expect(find('record-1').exists()).toBe(false)
    expect(find('rule-missed').text()).toContain(en.mySessions.ruleMissed.BP_OUTSIDE_WINDOW)
    expect(find('record-2').exists()).toBe(true)
    await wrapper.find('[data-test="next"]').trigger('click')
    await flushPromises()
    expect(find('record-2').exists()).toBe(false)
  })
})

describe('therapy rooms and therapists', () => {
  it('adds a room, and words a taken name', async () => {
    const addRoom = vi.fn().mockRejectedValueOnce(refusal(409)).mockResolvedValueOnce(undefined)
    const { wrapper } = await open(TherapyRoomsPage, fakeApi({ addRoom }))
    await click('add')
    await wrapper.find('[data-test="name"] input').setValue(' Room D ')
    await choose(wrapper, 'type', 'OIL')
    await submit('form')
    expect(wrapper.find('[data-test="error"]').text()).toBe(en.therapyRooms.conflict)
    await submit('form')
    expect(addRoom).toHaveBeenLastCalledWith({ name: 'Room D', roomType: 'OIL', active: true })
    expect(wrapper.find('[data-test="form"]').exists()).toBe(false)
  })

  it('changes a room at the version it was read, keeping its retired type', async () => {
    const { wrapper, api } = await open(TherapyRoomsPage)
    await wrapper.findAll('[data-test="edit"]')[1]!.trigger('click')
    expect(choices(wrapper, 'type')).toContain('STEAM')
    await submit('form')
    expect(api.changeRoom).toHaveBeenCalledWith(
      11,
      { name: 'Room B', roomType: 'STEAM', active: true },
      0,
    )
  })

  it('makes an account a therapist, and shows a field error', async () => {
    const addTherapist = vi
      .fn()
      .mockRejectedValueOnce(refusal(400, 'genderCode', 'NotBlank'))
      .mockResolvedValueOnce(undefined)
    const { wrapper } = await open(TherapistsPage, fakeApi({ addTherapist }))
    await click('add')
    await choose(wrapper, 'user', 2)
    await submit('form')
    expect(wrapper.find('[data-test="form"]').text()).toContain(en.validation.NotBlank)
    await choose(wrapper, 'gender', 'FEMALE')
    await submit('form')
    expect(addTherapist).toHaveBeenLastCalledWith(2, { genderCode: 'FEMALE', active: true })
  })

  it('changes a therapist, but not while offline', async () => {
    const { wrapper, api } = await open(TherapistsPage)
    await click('edit')
    expect(wrapper.find('[data-test="user"]').exists()).toBe(false)
    await offline()
    await submit('form')
    expect(api.changeTherapist).not.toHaveBeenCalled()
    vi.restoreAllMocks()
    window.dispatchEvent(new Event('online'))
    await flushPromises()
    await submit('form')
    expect(api.changeTherapist).toHaveBeenCalledWith(20, { genderCode: 'FEMALE', active: true }, 4)
  })
})

it.each([
  ['/therapy-schedule', 'treatment.plan.manage', true],
  ['/my-sessions', 'therapy.session.record', false],
  ['/admin/therapy-rooms', 'settings.edit', true],
  ['/admin/therapists', 'user.manage', true],
])('%s opens with %s only', async (path, key, needsConnection) => {
  const allowed = await mountApp(path, testUser({ permissions: [key] }))
  expect(allowed.router.currentRoute.value.path).toBe(path)
  expect(allowed.router.currentRoute.value.meta.needsConnection).toBe(needsConnection)
  document.body.innerHTML = ''
  const other = await mountApp(path, testUser({ permissions: ['patient.view'] }))
  expect(other.router.currentRoute.value.name).toBe('no-access')
})

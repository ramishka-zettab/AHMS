import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { mountApp, testUser } from '../../test/mountApp'
import AppointmentsPage from './AppointmentsPage.vue'

const TODAY = '2027-01-05'
const entry = (overrides: Record<string, unknown> = {}) => ({
  id: 31,
  time: '09:10:00',
  patientId: 7,
  pid: 'PID-7',
  patientName: 'Sample Patient',
  visitType: 'PAYING',
  status: 'BOOKED',
  reason: null,
  ...overrides,
})
const column = (overrides: Record<string, unknown> = {}) => ({
  doctorId: 5,
  date: TODAY,
  onLeave: false,
  sessions: [{ start: '09:00:00', end: '09:30:00' }],
  freeSlots: ['09:00:00', '09:20:00'],
  appointments: [entry()],
  ...overrides,
})
const calendar = (overrides: Record<string, unknown> = {}) => ({
  today: TODAY,
  doctors: [{ doctorId: 5, name: 'Sample Doctor', title: null, room: '2' }],
  columns: [column()],
  ...overrides,
})

function fakeApi(overrides: Record<string, unknown> = {}) {
  return {
    calendar: vi.fn().mockResolvedValue(calendar()),
    slots: vi.fn().mockResolvedValue(['09:00:00', '09:20:00']),
    book: vi.fn().mockResolvedValue({ id: 32 }),
    reschedule: vi.fn().mockResolvedValue(undefined),
    cancel: vi.fn().mockResolvedValue(undefined),
    noShow: vi.fn().mockResolvedValue(undefined),
    ...overrides,
  }
}

const queueApi = () => ({ checkIn: vi.fn().mockResolvedValue({ tokenNo: 'A-001', room: '2' }) })
const patientsApi = () => ({
  search: vi.fn().mockResolvedValue({
    items: [{ id: 7, pid: 'PID-7', name: 'Sample Patient', patientType: 'PAYING' }],
    page: 0,
    totalItems: 1,
  }),
  get: vi.fn().mockResolvedValue({
    id: 7,
    pid: 'PID-7',
    firstName: 'Sample',
    lastName: 'Patient',
    patientType: 'PAYING',
  }),
})
const referenceApi = {
  getList: vi.fn().mockResolvedValue({
    key: 'appointment_cancel_reason',
    name: 'Cancel reasons',
    items: [{ code: 'OTHER', labels: { en: 'Other' }, sortOrder: 1, active: true }],
  }),
}

async function open({
  api = fakeApi(),
  queue = queueApi(),
  patients = patientsApi(),
  permissions = ['appointment.manage', 'patient.view'],
  path = '/appointments',
} = {}) {
  const Stub = { template: '<div />' }
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/appointments', name: 'appointments', component: Stub },
      { path: '/patients/:id', name: 'patient-profile', component: Stub },
      { path: '/register', name: 'register-patient', component: Stub },
    ],
  })
  await router.push(path)
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore(pinia).apply({
    accessToken: 'test-access',
    refreshToken: 'test-refresh',
    user: testUser({ permissions }),
  })
  const wrapper = mount(AppointmentsPage, {
    props: {
      api,
      queueApi: queue,
      patientsApi: patients as never,
      referenceApi: referenceApi as never,
    },
    global: {
      plugins: [pinia, router, createAppVuetify(), createAppI18n('en')],
      stubs: { RouterLink: RouterLinkStub },
    },
    attachTo: document.body,
  })
  await flushPromises()
  const find = (id: string) => wrapper.find(`[data-test="${id}"]`)
  const click = async (id: string) => {
    await find(id).trigger('click')
    await flushPromises()
  }
  const submit = async (id: string) => {
    await find(id).trigger('submit')
    await flushPromises()
  }
  return { wrapper, router, api, queue, patients, find, click, submit }
}

const failure = (status: number, fieldErrors: unknown[] = []) =>
  new ApiRequestError(status, { ...UNKNOWN_ERROR, fieldErrors: fieldErrors as never })

afterEach(() => {
  document.body.innerHTML = ''
  vi.useRealTimers()
})

describe('appointment calendar', () => {
  it('shows a column per doctor with free times and appointments', async () => {
    const { wrapper, find } = await open()

    expect(wrapper.text()).toContain('Sample Doctor')
    expect(find('appointment-31').text()).toContain('Sample Patient')
    expect(find(`free-5-${TODAY}-09:00`).exists()).toBe(true)
    expect(find(`free-5-${TODAY}-09:10`).exists()).toBe(false)
  })

  it('asks for one doctor in the week view and moves by a week', async () => {
    const { api, click } = await open()

    await click('view-WEEK')
    expect(api.calendar).toHaveBeenLastCalledWith(expect.any(String), 'WEEK', 5)
    const shown = api.calendar.mock.lastCall![0] as string
    await click('next')

    const next = new Date(`${shown}T00:00:00Z`)
    next.setUTCDate(next.getUTCDate() + 7)
    expect(api.calendar).toHaveBeenLastCalledWith(next.toISOString().slice(0, 10), 'WEEK', 5)
  })

  it('books a free time for a searched patient', async () => {
    const { api, wrapper, find, click, submit } = await open()

    await click(`free-5-${TODAY}-09:20`)
    await find('query').find('input').setValue('Sample')
    await submit('search-form')
    await click('patient-7')
    await submit('booking-form')

    expect(api.book).toHaveBeenCalledWith({
      patientId: 7,
      doctorId: 5,
      date: TODAY,
      time: '09:20:00',
      visitType: 'PAYING',
      typeReason: null,
      reason: null,
    })
    expect(wrapper.text()).toContain('Appointment booked.')
    expect(find('booking-form').exists()).toBe(false)
  })

  it('says when the chosen time has just been taken', async () => {
    const api = fakeApi({
      book: vi.fn().mockRejectedValue(failure(400, [{ field: 'time', messageKey: 'x' }])),
    })
    const { find, click, submit } = await open({ api })

    await click(`free-5-${TODAY}-09:20`)
    await find('query').find('input').setValue('Sample')
    await submit('search-form')
    await click('patient-7')
    await submit('booking-form')

    expect(find('error').text()).toContain('not free any more')
  })

  it('offers no booking to a user who cannot look patients up', async () => {
    const { find } = await open({ permissions: ['appointment.manage'] })

    expect(find('new').exists()).toBe(false)
    expect(find(`free-5-${TODAY}-09:00`).exists()).toBe(false)
  })

  it("checks in today's appointment and shows the token", async () => {
    const { queue, wrapper, click } = await open()

    await click('appointment-31')
    await click('check-in')

    expect(queue.checkIn).toHaveBeenCalledWith(31)
    expect(wrapper.text()).toContain('A-001')
  })

  it('cancels with a reason from the list', async () => {
    const { api, wrapper, click, submit } = await open()

    await click('appointment-31')
    await click('cancel')
    const select = wrapper
      .findAllComponents({ name: 'VSelect' })
      .find((c) => c.attributes('data-test') === 'cancel-reason')!
    select.vm.$emit('update:modelValue', 'OTHER')
    await submit('cancel-form')

    expect(api.cancel).toHaveBeenCalledWith(31, 'OTHER')
  })

  it('reschedules to a free time', async () => {
    const { api, wrapper, click, submit } = await open()

    await click('appointment-31')
    await click('reschedule')
    wrapper
      .findAllComponents({ name: 'VSelect' })
      .find((c) => c.attributes('data-test') === 'move-time')!
      .vm.$emit('update:modelValue', '09:20:00')
    await submit('move-form')

    expect(api.reschedule).toHaveBeenCalledWith(31, { doctorId: 5, date: TODAY, time: '09:20:00' })
  })

  it('marks a no-show only for today', async () => {
    const later = calendar({ columns: [column({ date: '2027-01-06' })] })
    const api = fakeApi({ calendar: vi.fn().mockResolvedValue(later) })
    const { find, click } = await open({ api })

    await click('appointment-31')

    expect(find('no-show').exists()).toBe(false)
    expect(find('check-in').exists()).toBe(false)
    expect(find('reschedule').exists()).toBe(true)
  })

  it('offers no changes on an appointment that is over', async () => {
    const done = calendar({ columns: [column({ appointments: [entry({ status: 'ARRIVED' })] })] })
    const api = fakeApi({ calendar: vi.fn().mockResolvedValue(done) })
    const { find, click } = await open({ api })

    await click('appointment-31')

    for (const action of ['check-in', 'reschedule', 'cancel', 'no-show'])
      expect(find(action).exists()).toBe(false)
  })

  it('shows its messages in the language chosen afterwards', async () => {
    const { wrapper, find, click } = await open()
    await click('appointment-31')
    await click('no-show')

    ;(wrapper.vm.$i18n as { locale: string }).locale = 'ta'
    await flushPromises()

    expect(find('notice').text()).toBe(messages.ta.appointments.markedNoShow)
  })

  it('shows the appointment as the server now has it after a refused change', async () => {
    const cancelled = calendar({
      columns: [column({ appointments: [entry({ status: 'CANCELLED' })] })],
    })
    const api = fakeApi({
      calendar: vi.fn().mockResolvedValueOnce(calendar()).mockResolvedValue(cancelled),
      noShow: vi.fn().mockRejectedValue(failure(409)),
    })
    const { find, click } = await open({ api })

    await click('appointment-31')
    await click('no-show')

    expect(find('detail').text()).toContain('Cancelled')
    expect(find('no-show').exists()).toBe(false)
  })

  it.each(['reschedule', 'cancel'])(
    'closes the %s form when the appointment can no longer change',
    async (name) => {
      const done = calendar({ columns: [column({ appointments: [entry({ status: 'ARRIVED' })] })] })
      const api = fakeApi({
        calendar: vi.fn().mockResolvedValueOnce(calendar()).mockResolvedValue(done),
        noShow: vi.fn().mockRejectedValue(failure(409)),
      })
      const { find, click } = await open({ api })

      await click('appointment-31')
      await click(name)
      await click('no-show')

      expect(find('move-form').exists()).toBe(false)
      expect(find('cancel-form').exists()).toBe(false)
    },
  )

  it('drops a chosen time that has been taken meanwhile', async () => {
    const api = fakeApi({
      slots: vi
        .fn()
        .mockResolvedValueOnce(['09:00:00', '09:20:00'])
        .mockResolvedValue(['09:00:00']),
      book: vi.fn().mockRejectedValue(failure(400, [{ field: 'time', messageKey: 'x' }])),
    })
    const { find, click, submit } = await open({ api })

    await click(`free-5-${TODAY}-09:20`)
    await find('query').find('input').setValue('Sample')
    await submit('search-form')
    await click('patient-7')
    await submit('booking-form')

    const button = find('booking-form').find('button[type="submit"]')
    expect(button.attributes('disabled')).toBeDefined()
  })

  it('closes the panel of an appointment that has left the calendar', async () => {
    const moved = calendar({ columns: [column({ appointments: [] })] })
    const api = fakeApi({
      calendar: vi.fn().mockResolvedValueOnce(calendar()).mockResolvedValue(moved),
      noShow: vi.fn().mockRejectedValue(failure(409)),
    })
    const { find, click } = await open({ api })

    await click('appointment-31')
    await click('no-show')

    expect(find('detail').exists()).toBe(false)
  })

  it('cannot move to another panel while a change is being saved', async () => {
    const api = fakeApi({ noShow: vi.fn().mockReturnValue(new Promise(() => {})) })
    const { find, click } = await open({ api })

    await click('appointment-31')
    await click('no-show')

    for (const id of ['appointment-31', `free-5-${TODAY}-09:00`, 'new', 'next', 'view-WEEK'])
      expect(find(id).attributes('disabled'), id).toBeDefined()
  })

  it('goes back to today when the date is cleared', async () => {
    const { api, find, click } = await open()

    const input = find('date').find('input')
    await input.setValue('')
    await input.trigger('change')
    await flushPromises()
    await click('next')

    const dates = api.calendar.mock.calls.map((call) => call[0])
    expect(dates.every((d) => /^\d{4}-\d{2}-\d{2}$/.test(d as string))).toBe(true)
  })

  it('says why the calendar cannot show without a slot length', async () => {
    const api = fakeApi({
      calendar: vi
        .fn()
        .mockRejectedValue(failure(400, [{ field: 'tokenSlot', messageKey: 'validation.NotSet' }])),
    })
    const { find } = await open({ api })

    expect(find('error').text()).toContain('token slot length')
  })

  it('is closed to a user without appointment.manage', async () => {
    const { router } = await mountApp('/appointments', testUser({ permissions: [] }))

    expect(router.currentRoute.value.name).toBe('no-access')
  })
})

describe('booking for a patient passed in the address', () => {
  const path = '/appointments?patient=7'

  it('opens a booking with that patient and takes the id out of the address', async () => {
    const { router, api, patients, find, submit } = await open({ path })

    expect(patients.get).toHaveBeenCalledWith(7)
    expect(find('booking').text()).toContain('Sample Patient')
    expect(find('booking').text()).toContain('PID-7')
    await vi.waitFor(() => expect(router.currentRoute.value.fullPath).toBe('/appointments'))
    await submit('booking-form')
    // No time is chosen yet, so nothing is booked.
    expect(api.book).not.toHaveBeenCalled()
  })

  it('shows the error and opens nothing when the patient cannot be loaded', async () => {
    const patients = patientsApi()
    patients.get.mockRejectedValue(failure(404))
    const { find } = await open({ path, patients })

    expect(find('error').exists()).toBe(true)
    expect(find('booking').exists()).toBe(false)
  })

  it.each([
    ['a value that is not a patient id', { path: '/appointments?patient=abc' }],
    ['a user who may not view patients', { path, permissions: ['appointment.manage'] }],
  ])('ignores %s', async (_case, options) => {
    const { patients, find } = await open(options)

    expect(patients.get).not.toHaveBeenCalled()
    expect(find('booking').exists()).toBe(false)
  })

  it('keeps what the user opened while the patient was loading', async () => {
    let answer: (value: unknown) => void = () => {}
    const patients = patientsApi()
    patients.get.mockReturnValue(new Promise((resolve) => (answer = resolve)))
    const { find, click } = await open({ path, patients })

    await click('appointment-31')
    answer({ id: 7, pid: 'PID-7', firstName: 'Sample', patientType: 'PAYING' })
    await flushPromises()

    expect(find('detail').exists()).toBe(true)
    expect(find('booking').exists()).toBe(false)
  })
})

describe('booking fields at tablet width', () => {
  /** Beside each other below the lg breakpoint, the doctor's name and the date are cut off. */
  const widths = (form: { findAll: (selector: string) => { classes: () => string[] }[] }) =>
    form
      .findAll('.v-col-12')
      .map((col) => col.classes().filter((c) => /^v-col-(sm|md|lg)-/.test(c)))
  const stacked = [['v-col-lg-4'], ['v-col-lg-4'], ['v-col-lg-4']]

  it('stacks doctor, date and time in the booking form', async () => {
    const { find, click } = await open()
    await click('new')

    expect(widths(find('booking-form'))).toEqual(stacked)
  })

  it('stacks them in the reschedule form', async () => {
    const { find, click } = await open()
    await click('appointment-31')
    await click('reschedule')

    expect(widths(find('move-form'))).toEqual(stacked)
  })
})

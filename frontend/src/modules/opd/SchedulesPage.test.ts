import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { createAppVuetify } from '../../app/vuetify'
import { mountApp, testUser } from '../../test/mountApp'
import SchedulesPage from './SchedulesPage.vue'

// Monday 2027-01-04 to Sunday 2027-01-10; today is the Tuesday.
const days = (overrides: Record<number, object> = {}) =>
  [4, 5, 6, 7, 8, 9, 10].map((day, index) => ({
    date: `2027-01-${String(day).padStart(2, '0')}`,
    onLeave: false,
    booked: 0,
    sessions: [],
    ...overrides[index],
  }))

const week = {
  weekStart: '2027-01-04',
  today: '2027-01-05',
  doctors: [
    {
      doctorId: 5,
      name: 'Sample One',
      title: 'Physician',
      room: '2',
      registrationNumber: 'T-5',
      days: days({
        1: { booked: 3, sessions: [{ id: 11, start: '08:00:00', end: '12:00:00' }] },
        2: { onLeave: true },
      }),
    },
    {
      doctorId: 6,
      name: 'Sample Two',
      title: null,
      room: null,
      registrationNumber: 'T-6',
      days: days(),
    },
  ],
  upcomingLeave: [
    {
      id: 1,
      doctorId: 5,
      doctorName: 'Sample One',
      from: '2027-01-06',
      to: '2027-01-06',
      reason: 'Conference',
      toMove: 2,
    },
    {
      id: 2,
      doctorId: 6,
      doctorName: 'Sample Two',
      from: '2027-02-01',
      to: '2027-02-02',
      reason: 'Family',
      toMove: 0,
    },
  ],
}

function fakeApi(overrides: Record<string, unknown> = {}) {
  return {
    week: vi.fn().mockResolvedValue(week),
    addSession: vi.fn().mockResolvedValue({ id: 12, start: '13:00:00', end: '15:00:00' }),
    removeSession: vi.fn().mockResolvedValue(undefined),
    addLeave: vi.fn().mockResolvedValue({ id: 3, toMove: 4 }),
    cancelLeave: vi.fn().mockResolvedValue(undefined),
    ...overrides,
  }
}

async function open(api = fakeApi()) {
  const wrapper = mount(SchedulesPage, {
    props: { api },
    global: { plugins: [createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

afterEach(() => {
  document.body.innerHTML = ''
})

describe('doctor schedules', () => {
  it('cancels leave only after it is confirmed', async () => {
    const api = fakeApi()
    const wrapper = await open(api)

    await wrapper.find('[data-test="cancel-leave-1"]').trigger('click')
    expect(api.cancelLeave).not.toHaveBeenCalled()
    await wrapper.find('[data-test="keep-leave-1"]').trigger('click')
    expect(wrapper.find('[data-test="confirm-cancel-1"]').exists()).toBe(false)

    await wrapper.find('[data-test="cancel-leave-1"]').trigger('click')
    await wrapper.find('[data-test="confirm-cancel-1"]').trigger('click')
    await flushPromises()
    expect(api.cancelLeave).toHaveBeenCalledWith(1)
    expect(api.week).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('names the leave on each button and keeps the focus through the confirm step', async () => {
    const wrapper = await open()
    const find = (id: string) => wrapper.find(`[data-test="${id}"]`)
    expect(find('cancel-leave-1').attributes('aria-label')).toContain('Sample One')

    await find('cancel-leave-1').trigger('click')
    await flushPromises()
    expect(find('confirm-cancel-1').attributes('aria-label')).toContain('Sample One')
    expect(document.activeElement).toBe(find('keep-leave-1').element)

    await find('keep-leave-1').trigger('click')
    await flushPromises()
    expect(document.activeElement).toBe(find('cancel-leave-1').element)
    wrapper.unmount()
  })

  it('keeps showing the bookings of a day whose session was removed', async () => {
    const [first] = week.doctors
    const api = fakeApi({
      week: vi
        .fn()
        .mockResolvedValue({ ...week, doctors: [{ ...first, days: days({ 3: { booked: 2 } }) }] }),
    })
    const wrapper = await open(api)
    expect(wrapper.text()).toContain('2 booked')
    wrapper.unmount()
  })

  it('shows sessions with bookings, leave and empty days, with today marked', async () => {
    const wrapper = await open()
    const cell = (doctor: number, day: number) =>
      wrapper.find(`[data-test="cell-${doctor}-${day}"]`).text()
    expect(cell(5, 2)).toContain('08:00–12:00')
    expect(cell(5, 2)).toContain('3 booked')
    expect(cell(5, 3)).toContain('On leave')
    expect(cell(5, 1)).toBe('—')
    expect(wrapper.find('[data-test="day-2"]').text()).toContain('Today')
    expect(wrapper.find('[data-test="day-1"]').text()).not.toContain('Today')
    wrapper.unmount()
  })

  it('lists upcoming leave with what has to be moved, and the rooms today', async () => {
    const wrapper = await open()
    expect(wrapper.find('[data-test="leave-1"]').text()).toContain('2 to move')
    expect(wrapper.find('[data-test="leave-2"]').text()).toContain('No clashes')
    const open5 = wrapper.find('[data-test="room-5"]').text()
    for (const value of ['Sample One', 'Physician', 'T-5', '08:00–12:00'])
      expect(open5).toContain(value)
    expect(wrapper.find('[data-test="room-6"]').text()).toContain('Closed')
    wrapper.unmount()
  })

  it('adds and removes a session', async () => {
    const api = fakeApi()
    const wrapper = await open(api)
    await wrapper.find('[data-test="session-doctor"]').setValue('5')
    await wrapper.find('[data-test="weekday"]').setValue('2')
    await wrapper.find('[data-test="start"]').setValue('13:00')
    await wrapper.find('[data-test="end"]').setValue('15:00')
    await wrapper.find('[data-test="session-form"]').trigger('submit')
    await flushPromises()
    expect(api.addSession).toHaveBeenCalledWith(5, { weekday: 2, start: '13:00', end: '15:00' })

    await wrapper.find('[data-test="remove-11"]').trigger('click')
    await flushPromises()
    expect(api.removeSession).toHaveBeenCalledWith(11)
    expect(api.week).toHaveBeenCalledTimes(3)
    wrapper.unmount()
  })

  it('adds leave and says how many bookings have to be moved', async () => {
    const api = fakeApi()
    const wrapper = await open(api)
    expect(wrapper.find('[data-test="from"]').attributes('min')).toBe('2027-01-05')
    await wrapper.find('[data-test="leave-doctor"]').setValue('5')
    await wrapper.find('[data-test="from"]').setValue('2027-01-08')
    await wrapper.find('[data-test="to"]').setValue('2027-01-09')
    await wrapper.find('[data-test="reason"]').setValue(' Conference ')
    await wrapper.find('[data-test="leave-form"]').trigger('submit')
    await flushPromises()
    expect(api.addLeave).toHaveBeenCalledWith(5, {
      from: '2027-01-08',
      to: '2027-01-09',
      reason: 'Conference',
    })
    expect(wrapper.find('[data-test="saved"]').text()).toContain('4 to move')
    wrapper.unmount()
  })

  it('says when a session overlaps, and shows the server field errors', async () => {
    const api = fakeApi({
      addSession: vi.fn().mockRejectedValue(new ApiRequestError(409, UNKNOWN_ERROR)),
      addLeave: vi.fn().mockRejectedValue(
        new ApiRequestError(400, {
          ...UNKNOWN_ERROR,
          fieldErrors: [{ field: 'from', messageKey: 'validation.PastDate' }],
        }),
      ),
    })
    const wrapper = await open(api)
    await wrapper.find('[data-test="session-doctor"]').setValue('5')
    await wrapper.find('[data-test="session-form"]').trigger('submit')
    await flushPromises()
    expect(wrapper.find('[data-test="error"]').text()).toContain(messages.en.schedules.overlap)
    await wrapper.find('[data-test="leave-doctor"]').setValue('5')
    await wrapper.find('[data-test="leave-form"]').trigger('submit')
    await flushPromises()
    expect(wrapper.find('[data-test="leave-form"]').text()).toContain(
      messages.en.validation.PastDate,
    )
    wrapper.unmount()
  })

  it('is closed to a user without appointment.manage', async () => {
    const { router } = await mountApp('/schedules', testUser({ permissions: ['user.manage'] }))
    expect(router.currentRoute.value.name).toBe('no-access')
  })

  it('needs a connection', async () => {
    const { router } = await mountApp(
      '/schedules',
      testUser({ permissions: ['appointment.manage'] }),
    )
    expect(router.currentRoute.value.meta.needsConnection).toBe(true)
  })
})

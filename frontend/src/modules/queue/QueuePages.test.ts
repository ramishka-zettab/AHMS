import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Component } from 'vue'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import type { QueueApi } from './api'
import QueueBoardPage from './QueueBoardPage.vue'
import QueueDisplayPage from './QueueDisplayPage.vue'
import TokenTicket from './TokenTicket.vue'
import { REFRESH_MS, type QueueEntry, type QueueTicket } from './types'

const t = messages.en.queue

const entry = (id: number, overrides: Partial<QueueEntry> = {}): QueueEntry => ({
  tokenId: id,
  tokenNo: `W-00${id}`,
  patientId: id,
  pid: `PID-T${id}`,
  patientName: `Sample ${id}`,
  visitType: 'PAYING',
  late: false,
  ...overrides,
})

const ticket: QueueTicket = {
  tokenId: 9,
  tokenNo: 'A-009',
  room: '2',
  date: '2027-01-04',
  issuedAt: '2027-01-04T03:30:00Z',
}

function fakeApi(overrides: Partial<QueueApi> = {}) {
  return {
    board: vi.fn().mockResolvedValue({
      rooms: [
        {
          doctorId: 5,
          room: '2',
          title: null,
          current: entry(1),
          waiting: [entry(2, { late: true }), entry(3)],
        },
      ],
      booked: [
        {
          appointmentId: 7,
          doctorId: 5,
          room: '2',
          pid: 'PID-T7',
          patientName: 'Sample 7',
          startsAt: '2027-01-04T04:00:00Z',
        },
      ],
    }),
    display: vi
      .fn()
      .mockResolvedValue([
        { doctorId: 5, room: '2', title: null, current: 'W-001', next: ['A-002', 'W-003'] },
      ]),
    ticket: vi.fn().mockResolvedValue(ticket),
    callNext: vi.fn().mockResolvedValue({}),
    checkIn: vi.fn().mockResolvedValue(ticket),
    ...overrides,
  } as unknown as QueueApi & Record<string, ReturnType<typeof vi.fn>>
}

const conflict = () => new ApiRequestError(409, UNKNOWN_ERROR)

function mountWith(component: Component, api: QueueApi, pinia = createPinia()) {
  return mount(component, {
    props: { api },
    global: { plugins: [pinia, createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
}

const click = async (testId: string) => {
  document.querySelector<HTMLElement>(`[data-test="${testId}"]`)!.click()
  await flushPromises()
}

beforeEach(() => {
  sessionStorage.clear()
  vi.useFakeTimers()
})

afterEach(() => {
  vi.useRealTimers()
  document.body.innerHTML = ''
})

describe('queue board', () => {
  it('shows who is in consultation, who waits and who has not arrived', async () => {
    const wrapper = mountWith(QueueBoardPage, fakeApi())
    await flushPromises()
    expect(wrapper.find('[data-test="current-5"]').text()).toContain('W-001')
    expect(wrapper.find('[data-test="waiting-5"]').text()).toContain('Sample 2')
    expect(wrapper.find('[data-test="waiting-5"]').text()).toContain(t.late)
    expect(wrapper.find('[data-test="booked"]').text()).toContain('Sample 7')
    wrapper.unmount()
  })

  // In Tamil the title and the button do not fit side by side on a phone.
  it('lets the display button wrap under the title', async () => {
    const wrapper = mountWith(QueueBoardPage, fakeApi())
    await flushPromises()
    expect(wrapper.get('h1').element.parentElement!.classList).toContain('flex-wrap')
    wrapper.unmount()
  })

  it('calls next with the token it shows, then reloads', async () => {
    const api = fakeApi()
    const wrapper = mountWith(QueueBoardPage, api)
    await flushPromises()
    await click('call-next-5')
    expect(api.callNext).toHaveBeenCalledWith(5, 1)
    expect(api.board).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('says so and reloads when the queue had already moved', async () => {
    const api = fakeApi({ callNext: vi.fn().mockRejectedValue(conflict()) })
    const wrapper = mountWith(QueueBoardPage, api)
    await flushPromises()
    await click('call-next-5')
    expect(wrapper.find('[data-test="error"]').text()).toContain(t.conflict)
    expect(api.board).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('checks a booked patient in and offers the ticket', async () => {
    const api = fakeApi()
    const wrapper = mountWith(QueueBoardPage, api)
    await flushPromises()
    await click('check-in-7')
    expect(api.checkIn).toHaveBeenCalledWith(7)
    expect(document.querySelector('.token-ticket')?.textContent).toContain('A-009')
    wrapper.unmount()
  })

  it.each([
    [409, t.checkInRefused],
    [400, t.checkInUnavailable],
  ])('explains a refused check-in (%i) as a check-in problem', async (status, message) => {
    const api = fakeApi({
      checkIn: vi.fn().mockRejectedValue(new ApiRequestError(status, UNKNOWN_ERROR)),
    })
    const wrapper = mountWith(QueueBoardPage, api)
    await flushPromises()
    await click('check-in-7')
    expect(wrapper.find('[data-test="error"]').text()).toContain(message)
    wrapper.unmount()
  })

  it('ignores the second click of a double-click on call next', async () => {
    const api = fakeApi()
    const wrapper = mountWith(QueueBoardPage, api)
    await flushPromises()
    const button = document.querySelector('[data-test="call-next-5"]')!
    for (const detail of [1, 2]) {
      button.dispatchEvent(new MouseEvent('click', { bubbles: true, detail }))
      await flushPromises()
    }
    expect(api.callNext).toHaveBeenCalledOnce()
    wrapper.unmount()
  })

  it('does not ask the server while the screen is locked, and reloads at unlock', async () => {
    const api = fakeApi()
    const pinia = createPinia()
    const auth = useAuthStore(pinia)
    const wrapper = mountWith(QueueBoardPage, api, pinia)
    await flushPromises()

    auth.locked = true
    await vi.advanceTimersByTimeAsync(REFRESH_MS * 3)
    expect(api.board).toHaveBeenCalledTimes(1)

    auth.locked = false
    await flushPromises()
    expect(api.board).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('asks nothing when it opens already locked', async () => {
    const api = fakeApi()
    const pinia = createPinia()
    useAuthStore(pinia).locked = true
    const wrapper = mountWith(QueueBoardPage, api, pinia)
    await flushPromises()
    expect(api.board).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('refreshes on its own until it is closed', async () => {
    const api = fakeApi()
    const wrapper = mountWith(QueueBoardPage, api)
    await flushPromises()
    await vi.advanceTimersByTimeAsync(REFRESH_MS)
    expect(api.board).toHaveBeenCalledTimes(2)
    wrapper.unmount()
    await vi.advanceTimersByTimeAsync(REFRESH_MS)
    expect(api.board).toHaveBeenCalledTimes(2)
  })
})

describe('waiting-room display', () => {
  it('shows the token, the room and the next tokens, and refreshes', async () => {
    const api = fakeApi()
    const wrapper = mountWith(QueueDisplayPage, api)
    await flushPromises()
    const room = wrapper.find('[data-test="room-5"]').text()
    for (const part of ['W-001', '2', 'A-002', 'W-003']) expect(room).toContain(part)
    await vi.advanceTimersByTimeAsync(REFRESH_MS)
    expect(api.display).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('locks the session, so leaving the screen asks for the password', async () => {
    const pinia = createPinia()
    const auth = useAuthStore(pinia)
    auth.apply({
      accessToken: 'test-access',
      refreshToken: 'test-refresh',
      user: {
        id: 'u1',
        username: 'test.user',
        displayName: 'Test User',
        roles: [],
        permissions: [],
      },
    })
    const lock = vi.spyOn(auth, 'lock')
    const wrapper = mountWith(QueueDisplayPage, fakeApi(), pinia)
    expect(lock).toHaveBeenCalledWith(true)
    expect(auth.locked).toBe(true)
    wrapper.unmount()
    expect(auth.locked).toBe(true)
  })

  it('signs out when the server has refused the session', async () => {
    const api = fakeApi()
    const pinia = createPinia()
    const auth = useAuthStore(pinia)
    const wrapper = mountWith(QueueDisplayPage, api, pinia)
    await flushPromises()
    const clear = vi.spyOn(auth, 'clear')

    auth.refused = true
    vi.mocked(api.display).mockRejectedValue(new ApiRequestError(401, UNKNOWN_ERROR))
    await vi.advanceTimersByTimeAsync(REFRESH_MS)

    expect(clear).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('signs out when its session was locked by the idle lock, which cannot read the queue', async () => {
    const api = fakeApi()
    const pinia = createPinia()
    const auth = useAuthStore(pinia)
    const wrapper = mountWith(QueueDisplayPage, api, pinia)
    await flushPromises()
    const logout = vi.spyOn(auth, 'logout')

    auth.lockState = 'LOCKED'
    vi.mocked(api.display).mockRejectedValue(new ApiRequestError(401, UNKNOWN_ERROR))
    await vi.advanceTimersByTimeAsync(REFRESH_MS)

    expect(logout).toHaveBeenCalled()
    wrapper.unmount()
  })

  // AHMS-156: an offline session has no tokens. Once the server answers, only a sign-in can show the queue again.
  it('signs out of an offline session when the server answers again', async () => {
    const api = fakeApi()
    const pinia = createPinia()
    const auth = useAuthStore(pinia)
    auth.applyOffline({
      id: 'u1',
      username: 'test.user',
      displayName: 'Test User',
      roles: [],
      permissions: [],
    })
    vi.mocked(api.display).mockRejectedValue(new ApiRequestError(0, UNKNOWN_ERROR))
    const wrapper = mountWith(QueueDisplayPage, api, pinia)
    await flushPromises()
    expect(auth.isSignedIn).toBe(true)

    vi.mocked(api.display).mockRejectedValue(new ApiRequestError(401, UNKNOWN_ERROR))
    await vi.advanceTimersByTimeAsync(REFRESH_MS)

    expect(auth.isSignedIn).toBe(false)
    wrapper.unmount()
  })

  it('keeps the last tokens and says when it cannot refresh', async () => {
    const api = fakeApi()
    const wrapper = mountWith(QueueDisplayPage, api)
    await flushPromises()
    vi.mocked(api.display).mockRejectedValue(new ApiRequestError(0, UNKNOWN_ERROR))
    await vi.advanceTimersByTimeAsync(REFRESH_MS)
    expect(wrapper.text()).toContain('W-001')
    expect(wrapper.find('[data-test="stale"]').exists()).toBe(true)
    wrapper.unmount()
  })
})

describe('token ticket', () => {
  it('is not shown over the lock screen', async () => {
    const pinia = createPinia()
    const auth = useAuthStore(pinia)
    const wrapper = mount(TokenTicket, {
      props: { ticket },
      global: { plugins: [pinia, createAppVuetify(), createAppI18n('en')] },
      attachTo: document.body,
    })
    auth.locked = true
    await flushPromises()
    expect(document.querySelector('.token-ticket')).toBeNull()

    auth.locked = false
    await flushPromises()
    expect(document.querySelector('.token-ticket')).not.toBeNull()
    wrapper.unmount()
  })

  it('is printed in all three languages and carries no patient name', async () => {
    const print = vi.fn()
    vi.stubGlobal('print', print)
    const wrapper = mount(TokenTicket, {
      props: { ticket },
      global: { plugins: [createPinia(), createAppVuetify(), createAppI18n('en')] },
      attachTo: document.body,
    })
    const text = document.querySelector('.token-ticket')!.textContent
    expect(text).toContain('A-009')
    for (const locale of ['en', 'si', 'ta'] as const)
      expect(text).toContain(messages[locale].queue.ticket.token)
    await click('print')
    expect(print).toHaveBeenCalledOnce()
    wrapper.unmount()
    vi.unstubAllGlobals()
  })
})

describe('queue board without a connection', () => {
  afterEach(() => vi.restoreAllMocks())

  it('warns while offline and stops warning when the connection is back', async () => {
    const online = vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const wrapper = mountWith(QueueBoardPage, fakeApi())
    await flushPromises()
    expect(wrapper.get('[data-test="offline"]').text()).toContain(t.offline)

    online.mockReturnValue(true)
    window.dispatchEvent(new Event('online'))
    await flushPromises()
    expect(wrapper.find('[data-test="offline"]').exists()).toBe(false)
    wrapper.unmount()
  })
})

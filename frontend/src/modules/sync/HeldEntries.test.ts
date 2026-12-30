import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import type { ReferenceDataApi } from '../reference-data/api'
import HeldEntries from './HeldEntries.vue'
import type { HeldApi, HeldEntry } from './heldApi'

const t = messages.en.held

function entry(overrides: Partial<HeldEntry> = {}): HeldEntry {
  return {
    id: 1,
    deviceId: 'REC1',
    seq: 4,
    changeType: 'patient.register',
    authorId: '7',
    authorName: 'Sample Author',
    senderId: '8',
    senderName: 'Sample Sender',
    eventAt: '2026-12-18T08:00:00Z',
    enteredAt: '2026-12-18T08:05:00Z',
    receivedAt: '2026-12-19T08:00:00Z',
    related: [],
    alreadySettled: false,
    mayDecide: true,
    ...overrides,
  }
}

const payload = {
  tempNumber: 'TMP-REC1-0001',
  quick: false,
  registration: {
    firstName: 'Invented',
    sexCode: 'F',
    language: 'SI',
    email: null,
    allergies: [{ substance: 'Sample substance' }],
    otherList: [],
    privacyNotice: { signed: true },
    emergencyContact: null,
    cityCode: null,
    surprise: 'unexpected value',
  },
}

const referenceApi = {
  getList: vi.fn(async (key: string) => ({
    items:
      key === 'gender'
        ? [{ code: 'F', labels: { en: 'Female', si: null, ta: null }, active: true }]
        : [],
  })),
} as unknown as ReferenceDataApi

const page = (items: HeldEntry[]) => ({
  items,
  page: 0,
  size: 20,
  totalItems: items.length,
  totalPages: items.length ? 1 : 0,
})

const decision = (status: string, code: string | null = null) => ({
  id: 1,
  status,
  code,
  entityId: null,
})

function fakeApi(rows: HeldEntry[] = [entry()], overrides: Record<string, unknown> = {}) {
  return {
    list: vi.fn().mockResolvedValue(page(rows)),
    get: vi.fn().mockResolvedValue({ entry: rows[0], payload, cannotOpen: false }),
    approve: vi.fn().mockResolvedValue(decision('APPROVED')),
    refuse: vi.fn().mockResolvedValue(decision('REFUSED')),
    ...overrides,
  } as unknown as HeldApi & Record<'list' | 'get' | 'approve' | 'refuse', ReturnType<typeof vi.fn>>
}

const httpError = (status: number) => new ApiRequestError(status, UNKNOWN_ERROR)

async function mountPanel(api: HeldApi) {
  const wrapper = mount(HeldEntries, {
    props: { api, referenceApi },
    global: { plugins: [createPinia(), createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

type Panel = Awaited<ReturnType<typeof mountPanel>>
const find = (wrapper: Panel, testId: string) => wrapper.find(`[data-test="${testId}"]`)
const press = async (wrapper: Panel, testId: string) => {
  await find(wrapper, testId).trigger('click')
  await flushPromises()
}

async function opened(api: HeldApi) {
  const wrapper = await mountPanel(api)
  await press(wrapper, 'held-open-1')
  return wrapper
}

afterEach(() => {
  document.body.innerHTML = ''
})

describe('HeldEntries', () => {
  it('shows nothing to a user whose grant may not review entries', async () => {
    const wrapper = await mountPanel(
      fakeApi([], { list: vi.fn().mockRejectedValue(httpError(403)) }),
    )

    expect(wrapper.text()).toBe('')
  })

  it('says so when nothing is waiting', async () => {
    const wrapper = await mountPanel(fakeApi([]))

    expect(find(wrapper, 'held-empty').text()).toBe(t.empty)
  })

  it('lists entries without their content and reads none until asked', async () => {
    const api = fakeApi()
    const wrapper = await mountPanel(api)

    const list = find(wrapper, 'held-list').text()
    expect(list).toContain('Sample Author')
    expect(list).toContain('Sample Sender')
    expect(list).toContain(messages.en.syncStatus.changeType.patient_register)
    expect(find(wrapper, 'held-unverified').text()).toBe(t.unverified)
    expect(api.get).not.toHaveBeenCalled()
  })

  it('flags entries that share a number and those whose number is used', async () => {
    const wrapper = await mountPanel(
      fakeApi([
        entry({ related: [2] }),
        entry({ id: 2, related: [1] }),
        entry({ id: 3, seq: 9, alreadySettled: true }),
      ]),
    )

    expect(find(wrapper, 'held-row-1').text()).toContain(t.related.replace('{entries}', '2'))
    expect(find(wrapper, 'held-row-2').text()).toContain(t.related.replace('{entries}', '1'))
    expect(find(wrapper, 'held-row-3').text()).toContain(t.settled)
    expect(find(wrapper, 'held-row-3').text()).not.toContain('Same number')
  })

  it('offers no way to open an entry the user sent or is named in', async () => {
    const wrapper = await mountPanel(fakeApi([entry({ mayDecide: false })]))

    expect(find(wrapper, 'held-open-1').exists()).toBe(false)
    expect(find(wrapper, 'held-row-1').text()).toContain(t.notYours)
  })

  it('shows the content in readable words after one read', async () => {
    const api = fakeApi()
    const wrapper = await opened(api)

    const content = find(wrapper, 'held-content').text()
    const field = messages.en.registration.field
    expect(content).toContain(field.firstName)
    expect(content).toContain('Invented')
    expect(content).toContain('Female')
    expect(content).toContain(messages.en.registration.language.SI)
    expect(content).toContain(t.yes)
    expect(content).toContain(t.no)
    expect(content).toContain(`${field.substance} (1)`)
    expect(content).toContain(messages.en.clashes.blank)
    expect(content).toContain(messages.en.clashes.field.emergencyName)
    expect(content).not.toContain('registration.emergencyContact')
    expect(content).not.toContain('otherList')
    // Nothing is left out: a field this screen does not know is shown by its own name.
    expect(content).toContain('registration.surprise')
    expect(content).toContain('unexpected value')
    expect(api.get).toHaveBeenCalledTimes(1)
  })

  it('never gives a field’s label to a value stored somewhere else', async () => {
    const wrapper = await opened(
      fakeApi([entry()], {
        get: vi.fn().mockResolvedValue({
          entry: entry(),
          payload: { 'registration.firstName': 'Disguised' },
          cannotOpen: false,
        }),
      }),
    )

    const content = find(wrapper, 'held-content').text()
    expect(content).toContain('registration.firstName')
    expect(content).not.toContain(messages.en.registration.field.firstName)
  })

  it('offers only refusal for an entry the server cannot open', async () => {
    const wrapper = await opened(
      fakeApi([entry()], {
        get: vi.fn().mockResolvedValue({ entry: entry(), payload: null, cannotOpen: true }),
      }),
    )

    expect(find(wrapper, 'held-cannot-open').text()).toBe(t.cannotOpen)
    expect(find(wrapper, 'held-approve').exists()).toBe(false)
    expect(find(wrapper, 'held-refuse').exists()).toBe(true)
  })

  it('cannot approve an entry whose number is used', async () => {
    const wrapper = await opened(fakeApi([entry({ alreadySettled: true })]))

    expect(find(wrapper, 'held-approve').exists()).toBe(false)
    expect(find(wrapper, 'held-refuse').exists()).toBe(true)
  })

  it.each([
    ['approve', t.approved],
    ['refuse', t.refused],
  ] as const)('%s only after confirmation', async (action, message) => {
    const api = fakeApi()
    const wrapper = await opened(api)

    await press(wrapper, `held-${action}`)
    expect(api[action]).not.toHaveBeenCalled()
    await press(wrapper, 'held-cancel')
    expect(find(wrapper, 'held-confirm').exists()).toBe(false)

    await press(wrapper, `held-${action}`)
    await press(wrapper, 'held-confirm-yes')

    expect(api[action]).toHaveBeenCalledExactlyOnceWith(1)
    expect(find(wrapper, 'held-outcome').text()).toContain(message.replace('{id}', '1'))
    expect(find(wrapper, 'held-detail').exists()).toBe(false)
    expect(api.list).toHaveBeenCalledTimes(2)
    expect(wrapper.emitted('decided')).toHaveLength(1)
  })

  it('says when an approval became a clash', async () => {
    const wrapper = await opened(
      fakeApi([entry()], {
        approve: vi.fn().mockResolvedValue(decision('APPROVED', 'VERSION_CONFLICT')),
      }),
    )

    await press(wrapper, 'held-approve')
    await press(wrapper, 'held-confirm-yes')

    expect(find(wrapper, 'held-outcome').text()).toContain(t.approvedClash.replace('{id}', '1'))
  })

  it.each([
    ['WAITS_FOR_EARLIER', t.reason.WAITS_FOR_EARLIER],
    ['SOMETHING_NEW', t.reason.other.replace('{code}', 'SOMETHING_NEW')],
  ])('keeps the entry open and gives the reason %s', async (code, reason) => {
    const api = fakeApi([entry()], {
      approve: vi.fn().mockResolvedValue(decision('OPEN', code)),
    })
    const wrapper = await opened(api)

    await press(wrapper, 'held-approve')
    await press(wrapper, 'held-confirm-yes')

    const outcome = find(wrapper, 'held-outcome').text()
    expect(outcome).toContain(t.stillOpen)
    expect(outcome).toContain(reason)
    expect(find(wrapper, 'held-detail').exists()).toBe(true)
    expect(api.get).toHaveBeenCalledTimes(1)
  })

  it('says when the user may not open the entry', async () => {
    const wrapper = await opened(
      fakeApi([entry()], { get: vi.fn().mockRejectedValue(httpError(403)) }),
    )

    expect(find(wrapper, 'held-error').text()).toContain(t.forbidden)
    expect(find(wrapper, 'held-detail').exists()).toBe(false)
  })

  it('reads the list again when the entry is no longer waiting', async () => {
    const api = fakeApi([entry()], { approve: vi.fn().mockRejectedValue(httpError(409)) })
    const wrapper = await opened(api)

    await press(wrapper, 'held-approve')
    await press(wrapper, 'held-confirm-yes')

    expect(find(wrapper, 'held-error').text()).toContain(t.gone)
    expect(find(wrapper, 'held-detail').exists()).toBe(false)
    expect(api.list).toHaveBeenCalledTimes(2)
  })
})

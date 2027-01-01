import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { useAuthStore } from '../../core/auth/authStore'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { testUser } from '../../test/mountApp'
import type { DoctorsApi } from '../opd/doctorsApi'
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

const fakeDoctors = (list = vi.fn().mockResolvedValue([{ id: 3, name: 'Dr Sample' }])) =>
  ({ list }) as unknown as DoctorsApi

async function mountPanel(
  api: HeldApi,
  { doctorsApi = fakeDoctors(), permissions = ['conflict.resolve', 'user.manage'] } = {},
) {
  const pinia = createPinia()
  useAuthStore(pinia).apply({
    accessToken: 'a',
    refreshToken: 'r',
    user: testUser({ permissions }),
  })
  const wrapper = mount(HeldEntries, {
    props: { api, referenceApi, doctorsApi },
    global: { plugins: [pinia, createAppVuetify(), createAppI18n('en')] },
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

async function opened(api: HeldApi, options?: Parameters<typeof mountPanel>[1]) {
  const wrapper = await mountPanel(api, options)
  await press(wrapper, 'held-open-1')
  return wrapper
}

/** The value shown beside a label in the content. */
const valueOf = (wrapper: Panel, label: string) =>
  find(wrapper, 'held-content')
    .findAll('tr')
    .find((row) => row.find('th').text() === label)
    ?.find('td')
    .text()

/** An opened entry of one change type, holding `content`. */
function openedWith(
  changeType: string,
  content: unknown,
  options?: Parameters<typeof mountPanel>[1],
) {
  const row = entry({ changeType })
  const get = vi.fn().mockResolvedValue({ entry: row, payload: content, cannotOpen: false })
  return opened(fakeApi([row], { get }), options)
}

const update = (details: Record<string, unknown>) =>
  openedWith('patient.update', {
    pid: 'P-1',
    details: { version: 1, mobile: '0700000000', patientType: 'PAYING', ...details },
  })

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
    expect(content).not.toContain(t.clearedByUpdate)
    expect(content).not.toContain(t.contactUnchanged)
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

  it.each([
    ['absent', {}],
    ['null', { email: null, emergencyContact: null }],
    ['blank', { email: ' ', address: '', cityCode: '' }],
  ])('says what an update with %s fields does to the record', async (_, details) => {
    const wrapper = await update(details)
    const field = messages.en.registration.field

    expect(valueOf(wrapper, field.email)).toBe(t.clearedByUpdate)
    expect(valueOf(wrapper, field.address)).toBe(t.addressOrCityNeeded)
    expect(valueOf(wrapper, field.cityCode)).toBe(t.addressOrCityNeeded)
    expect(valueOf(wrapper, messages.en.clashes.field.emergencyName)).toBe(t.contactUnchanged)
  })

  it('says which of address and city an update clears when the other is given', async () => {
    const wrapper = await update({ address: '1 Invented Lane' })
    const field = messages.en.registration.field

    expect(valueOf(wrapper, field.address)).toBe('1 Invented Lane')
    expect(valueOf(wrapper, field.cityCode)).toBe(t.clearedByUpdate)
  })

  it('does not call an empty emergency contact unchanged', async () => {
    const wrapper = await update({ emergencyContact: {} })

    expect(valueOf(wrapper, messages.en.clashes.field.emergencyName)).toBe(
      messages.en.clashes.blank,
    )
  })

  const walkIn = { pid: 'P-1', doctorId: 3, tokenNo: 'W-REC1-001' }

  it('names the values of a bed change as what they are', async () => {
    const wrapper = await openedWith('ipd.bed-state', {
      bedId: 5,
      from: 'FREE',
      to: 'BLOCKED',
      reason: 'Broken',
      seen: 'mark-1',
      mark: 'mark-2',
    })

    expect(valueOf(wrapper, messages.en.beds.reason)).toBe('Broken')
    expect(valueOf(wrapper, t.field.seen)).toBe('mark-1')
    expect(valueOf(wrapper, t.field.mark)).toBe('mark-2')
  })

  it('words the state a session end was based on', async () => {
    const wrapper = await openedWith('treatment.session-end', {
      sessionId: 4,
      outcome: 'SKIPPED',
      reasonCode: 'OTHER',
      from: 'IN_PROGRESS',
    })

    expect(valueOf(wrapper, t.field.fromState)).toBe(messages.en.therapySchedule.status.IN_PROGRESS)
  })

  it('names the doctor of a walk-in', async () => {
    const wrapper = await openedWith('opd.walk-in', walkIn)

    expect(valueOf(wrapper, t.field.doctorId)).toBe('Dr Sample (3)')
  })

  it.each([
    ['the user may not read doctor profiles', { permissions: ['conflict.resolve'] }],
    [
      'the profiles cannot be read',
      { doctorsApi: fakeDoctors(vi.fn().mockRejectedValue(httpError(500))) },
    ],
    ['no profile has that number', { doctorsApi: fakeDoctors(vi.fn().mockResolvedValue([])) }],
  ])('gives the doctor’s number when %s', async (_, options) => {
    const wrapper = await openedWith('opd.walk-in', walkIn, options)

    expect(valueOf(wrapper, t.field.doctorId)).toBe('3')
  })

  it('does not ask for profiles the user may not read, or for an entry without a doctor', async () => {
    const list = vi.fn().mockResolvedValue([])
    await openedWith('opd.walk-in', walkIn, {
      doctorsApi: fakeDoctors(list),
      permissions: ['conflict.resolve'],
    })
    await opened(fakeApi(), { doctorsApi: fakeDoctors(list) })

    expect(list).not.toHaveBeenCalled()
  })

  it('does not say nothing is waiting when the list could not be read', async () => {
    const wrapper = await mountPanel(
      fakeApi([], { list: vi.fn().mockRejectedValue(httpError(500)) }),
    )

    expect(find(wrapper, 'held-error').text()).toContain(messages.en.error.unknown)
    expect(find(wrapper, 'held-empty').exists()).toBe(false)
  })

  const twoPages = (items: HeldEntry[], totalPages = 2) => ({ ...page(items), totalPages })
  const paged = () => vi.fn(async (index: number) => twoPages([entry({ id: index + 1 })]))

  it('asks for the next and previous page and closes the open entry', async () => {
    const list = paged()
    const wrapper = await opened(fakeApi([entry()], { list }))

    await press(wrapper, 'held-next')

    expect(list).toHaveBeenLastCalledWith(1, 20)
    expect(find(wrapper, 'held-row-2').exists()).toBe(true)
    expect(find(wrapper, 'held-detail').exists()).toBe(false)

    await press(wrapper, 'held-prev')

    expect(list).toHaveBeenLastCalledWith(0, 20)
    expect(find(wrapper, 'held-row-1').exists()).toBe(true)
  })

  it('steps back when the only entry of the last page is decided', async () => {
    let decided = false
    const list = vi.fn(async (index: number) => {
      if (!decided) return twoPages([entry({ id: index + 1 })])
      return twoPages(index === 0 ? [entry()] : [], 1)
    })
    const refuse = vi.fn(async () => {
      decided = true
      return decision('REFUSED')
    })
    const get = vi.fn().mockResolvedValue({ entry: entry({ id: 2 }), payload, cannotOpen: false })
    const wrapper = await mountPanel(fakeApi([entry()], { list, refuse, get }))
    await press(wrapper, 'held-next')
    await press(wrapper, 'held-open-2')

    await press(wrapper, 'held-refuse')
    await press(wrapper, 'held-confirm-yes')

    expect(list).toHaveBeenLastCalledWith(0, 20)
    expect(find(wrapper, 'held-row-1').exists()).toBe(true)
    expect(find(wrapper, 'held-empty').exists()).toBe(false)
  })

  it('stops offering approval once the list says the number is used', async () => {
    const list = vi
      .fn()
      .mockResolvedValueOnce(page([entry()]))
      .mockResolvedValue(page([entry({ alreadySettled: true })]))
    const approve = vi.fn().mockResolvedValue(decision('OPEN', 'SEQUENCE_ALREADY_USED'))
    const wrapper = await opened(fakeApi([entry()], { list, approve }))

    await press(wrapper, 'held-approve')
    await press(wrapper, 'held-confirm-yes')

    expect(find(wrapper, 'held-approve').exists()).toBe(false)
    expect(find(wrapper, 'held-refuse').exists()).toBe(true)
  })

  it('keeps the entry opened last when an earlier one answers late', async () => {
    let answerFirst: (value: unknown) => void = () => {}
    const get = vi.fn((id: number) =>
      id === 1
        ? new Promise((resolve) => (answerFirst = resolve))
        : Promise.resolve({ entry: entry({ id }), payload, cannotOpen: false }),
    )
    const wrapper = await mountPanel(fakeApi([entry(), entry({ id: 2 })], { get }))

    await press(wrapper, 'held-open-1')
    await press(wrapper, 'held-open-2')
    answerFirst({ entry: entry(), payload, cannotOpen: false })
    await flushPromises()

    expect(find(wrapper, 'held-detail').text()).toContain(t.detailTitle.replace('{id}', '2'))
  })
})

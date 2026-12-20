import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import type { DuplicatesApi } from './api'
import DuplicateReviewPage from './DuplicateReviewPage.vue'
import type { DuplicateFlag, DuplicatePatient } from './types'

const t = messages.en.duplicates

function person(id: number, overrides: Partial<DuplicatePatient> = {}): DuplicatePatient {
  return {
    id,
    pid: `PID-T${id}`,
    firstName: `First${id}`,
    lastName: 'Sample',
    dateOfBirth: '1990-01-02',
    sexCode: 'F',
    mobile: `07000000${id}`,
    nic: null,
    cityCode: null,
    status: 'ACTIVE',
    ...overrides,
  }
}

function flag(id: number, overrides: Partial<DuplicateFlag> = {}): DuplicateFlag {
  return {
    id,
    status: 'OPEN',
    score: 85,
    reasons: ['SAME_NAME', 'SAME_DOB'],
    createdAt: '2026-01-01T00:00:00Z',
    decisionReason: null,
    primaryPatientId: null,
    decidedBy: null,
    decidedAt: null,
    patient: person(id * 10),
    candidate: person(id * 10 + 1),
    ...overrides,
  }
}

const page = (items: DuplicateFlag[]) => ({
  items,
  page: 0,
  size: 20,
  totalItems: items.length,
  totalPages: 1,
})

function fakeApi(overrides: Partial<DuplicatesApi> = {}) {
  return {
    list: vi
      .fn()
      .mockResolvedValue(page([flag(1), flag(2, { score: 40, reasons: ['SAME_PHONE'] })])),
    notDuplicate: vi.fn().mockResolvedValue(flag(1, { status: 'NOT_DUPLICATE' })),
    confirm: vi.fn().mockResolvedValue(flag(1, { status: 'CONFIRMED' })),
    undo: vi.fn().mockResolvedValue(flag(1)),
    ...overrides,
  } as unknown as DuplicatesApi & Record<string, ReturnType<typeof vi.fn>>
}

async function mountPage(api: DuplicatesApi) {
  const wrapper = mount(DuplicateReviewPage, {
    props: { api },
    global: { plugins: [createPinia(), createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

type Wrapper = Awaited<ReturnType<typeof mountPage>>

async function select(wrapper: Wrapper, row = 0) {
  await wrapper.findAll('[data-test="row"]')[row]!.trigger('click')
  await flushPromises()
}

afterEach(() => {
  document.body.innerHTML = ''
})

describe('duplicate review page', () => {
  it('asks for the open flags first and lists both patients, score and reasons', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    expect(api.list).toHaveBeenCalledWith('OPEN', 0, 20)
    const rows = wrapper.findAll('[data-test="row"]')
    expect(rows).toHaveLength(2)
    const first = rows[0]!.text()
    expect(first).toContain('PID-T10')
    expect(first).toContain('PID-T11')
    expect(first).toContain('First10 Sample')
    expect(first).toContain('85')
    expect(first).toContain(t.reason.SAME_NAME)
    expect(first).toContain(t.reason.SAME_DOB)
  })

  it('shows an empty note when the queue has nothing', async () => {
    const wrapper = await mountPage(fakeApi({ list: vi.fn().mockResolvedValue(page([])) }))
    expect(wrapper.get('[data-test="empty"]').text()).toBe(t.empty)
  })

  it('loads the chosen status', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await wrapper.get('[data-test="status-CONFIRMED"]').trigger('click')
    await flushPromises()
    expect(api.list).toHaveBeenLastCalledWith('CONFIRMED', 0, 20)
  })

  it('shows both records side by side when a row is selected, marking matching fields', async () => {
    const wrapper = await mountPage(fakeApi())
    expect(wrapper.find('[data-test="compare"]').exists()).toBe(false)
    await select(wrapper)
    const compare = wrapper.get('[data-test="compare"]')
    const text = compare.text()
    expect(text).toContain('PID-T10')
    expect(text).toContain('PID-T11')
    expect(text).toContain('First10')
    expect(text).toContain('First11')
    expect(text).toContain('0700000010')
    expect(text).toContain('0700000011')
    expect(compare.find('[data-test="match-dateOfBirth"]').exists()).toBe(true)
    expect(compare.find('[data-test="match-mobile"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="link-note"]').text()).toBe(t.linkNote)
  })

  it('keeps "Not the same person" off until the reason has 4 characters after trimming', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await select(wrapper)
    const button = () => wrapper.get('[data-test="not-duplicate"]')
    const reason = wrapper.get('[data-test="reason"] textarea')
    expect(button().attributes('disabled')).toBeDefined()
    await reason.setValue('  ab  ')
    expect(button().attributes('disabled')).toBeDefined()
    await reason.setValue('  Twin  ')
    expect(button().attributes('disabled')).toBeUndefined()
    await button().trigger('click')
    await flushPromises()
    expect(api.notDuplicate).toHaveBeenCalledExactlyOnceWith(1, 'Twin')
    expect(api.list).toHaveBeenCalledTimes(2)
  })

  it('needs a primary choice, then sends the chosen patient id to confirm', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await select(wrapper)
    const button = () => wrapper.get('[data-test="confirm"]')
    expect(button().attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="primary-candidate"] input').setValue(true)
    expect(button().attributes('disabled')).toBeUndefined()
    await button().trigger('click')
    await flushPromises()
    expect(api.confirm).toHaveBeenCalledExactlyOnceWith(1, 11)
    expect(api.list).toHaveBeenCalledTimes(2)
  })

  it('shows a decided flag with its decision and offers undo, not the decision forms', async () => {
    const decided = flag(3, {
      status: 'NOT_DUPLICATE',
      decisionReason: 'Twin brothers',
      decidedBy: 'reviewer.one',
    })
    const api = fakeApi({
      list: vi.fn().mockResolvedValue(page([decided])),
    } as Partial<DuplicatesApi>)
    const wrapper = await mountPage(api)
    await select(wrapper)
    expect(wrapper.find('[data-test="reason"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="confirm"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="decision"]').text()).toContain('Twin brothers')
    await wrapper.get('[data-test="undo"]').trigger('click')
    await flushPromises()
    expect(api.undo).toHaveBeenCalledExactlyOnceWith(3)
    expect(api.list).toHaveBeenCalledTimes(2)
  })

  it('names the primary record of a confirmed flag', async () => {
    const confirmed = flag(4, { status: 'CONFIRMED', primaryPatientId: 41 })
    const wrapper = await mountPage(
      fakeApi({ list: vi.fn().mockResolvedValue(page([confirmed])) } as Partial<DuplicatesApi>),
    )
    await select(wrapper)
    expect(wrapper.get('[data-test="decision"]').text()).toContain('PID-T41')
  })

  it('tells the reviewer the flag was already decided on a conflict, and reloads', async () => {
    const api = fakeApi({
      notDuplicate: vi.fn().mockRejectedValue(new ApiRequestError(409, UNKNOWN_ERROR)),
    } as Partial<DuplicatesApi>)
    const wrapper = await mountPage(api)
    await select(wrapper)
    await wrapper.get('[data-test="reason"] textarea').setValue('Different people')
    await wrapper.get('[data-test="not-duplicate"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="error"]').text()).toBe(t.conflict)
    expect(api.list).toHaveBeenCalledTimes(2)
  })

  it('shows a translated message when the queue cannot be loaded', async () => {
    const api = fakeApi({
      list: vi.fn().mockRejectedValue(new ApiRequestError(403, UNKNOWN_ERROR)),
    } as Partial<DuplicatesApi>)
    const wrapper = await mountPage(api)
    expect(wrapper.get('[data-test="error"]').text()).toBe(messages.en.error.http['403'])
  })
})

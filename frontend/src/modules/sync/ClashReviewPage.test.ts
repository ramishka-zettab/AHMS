import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import ClashReviewPage from './ClashReviewPage.vue'
import type { Conflict, ConflictsApi } from './conflictsApi'
import HeldEntries from './HeldEntries.vue'
import type { HeldApi } from './heldApi'

const t = messages.en.clashes

function clash(overrides: Partial<Conflict> = {}): Conflict {
  return {
    id: 1,
    kind: 'RECORD',
    status: 'OPEN',
    entity: 'patient',
    entityId: '5',
    label: 'PID-T5 Sample Person',
    deviceId: 'REC2',
    serverDeviceId: 'REC1',
    eventAt: '2026-12-18T08:00:00Z',
    valuesHidden: false,
    deviceValues: { mobile: '0700000002', email: 'b@example.test', patientType: 'PAYING' },
    serverValues: { mobile: '0700000001', email: 'a@example.test', patientType: 'PAYING' },
    currentValues: { mobile: '0700000001', email: 'a@example.test', patientType: 'PAYING' },
    currentVersion: 4,
    resolution: null,
    correctionRef: null,
    ...overrides,
  }
}

const stock = clash({
  kind: 'STOCK',
  entity: 'batch',
  label: null,
  deviceValues: { quantity: '5' },
  serverValues: { quantity: '2' },
  currentValues: null,
  currentVersion: null,
})

const page = (items: Conflict[]) => ({
  items,
  page: 0,
  size: 20,
  totalItems: items.length,
  totalPages: items.length ? 1 : 0,
})

function fakeApi(detail: Conflict = clash(), overrides: Partial<ConflictsApi> = {}) {
  return {
    list: vi.fn().mockResolvedValue(page([detail])),
    get: vi.fn().mockResolvedValue(detail),
    resolve: vi.fn().mockResolvedValue({ ...detail, status: 'RESOLVED' }),
    ...overrides,
  } as unknown as ConflictsApi & Record<string, ReturnType<typeof vi.fn>>
}

const noHeld = () =>
  ({
    list: vi.fn().mockResolvedValue({ items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 }),
  }) as unknown as HeldApi

async function open(api: ConflictsApi, heldApi: HeldApi = noHeld()) {
  const wrapper = mount(ClashReviewPage, {
    props: { api, heldApi },
    global: { plugins: [createPinia(), createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await flushPromises()
  const row = wrapper.find('[data-test="row"]')
  if (row.exists()) {
    await row.trigger('click')
    await flushPromises()
  }
  return wrapper
}

type Page = Awaited<ReturnType<typeof open>>
const press = async (wrapper: Page, testId: string) => {
  await wrapper.find(`[data-test="${testId}"]`).trigger('click')
  await flushPromises()
}

afterEach(() => {
  document.body.innerHTML = ''
})

describe('ClashReviewPage', () => {
  it('says so when there is nothing to review', async () => {
    const wrapper = await open(fakeApi(clash(), { list: vi.fn().mockResolvedValue(page([])) }))

    expect(wrapper.find('[data-test="empty"]').text()).toBe(t.empty)
  })

  it('shows both versions side by side and marks what differs', async () => {
    const wrapper = await open(fakeApi())

    const compare = wrapper.find('[data-test="compare"]').text()
    expect(compare).toContain('0700000002')
    expect(compare).toContain('0700000001')
    expect(wrapper.find('[data-test="take-mobile"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="take-patientType"]').exists()).toBe(false)
  })

  it.each([
    ['keep-device', 'KEEP_DEVICE'],
    ['keep-server', 'KEEP_SERVER'],
  ])('%s sends the version the person saw', async (button, choice) => {
    const api = fakeApi()
    const wrapper = await open(api)

    await press(wrapper, button)

    expect(api.resolve).toHaveBeenCalledWith(1, { choice, serverVersion: 4 })
  })

  it('merges only the ticked fields', async () => {
    const api = fakeApi()
    const wrapper = await open(api)
    expect(wrapper.find('[data-test="merge"]').attributes('disabled')).toBeDefined()

    await wrapper.find('[data-test="take-email"] input').setValue(true)
    await press(wrapper, 'merge')

    expect(api.resolve).toHaveBeenCalledWith(1, {
      choice: 'MERGE',
      deviceFields: ['email'],
      serverVersion: 4,
    })
  })

  it('offers a stock clash only a correcting transaction', async () => {
    const api = fakeApi(stock)
    const wrapper = await open(api)

    expect(wrapper.find('[data-test="keep-device"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="keep-server"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="merge"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="correct"]').attributes('disabled')).toBeDefined()

    await wrapper.find('[data-test="reference"] input').setValue(' ADJ-1 ')
    await press(wrapper, 'correct')

    expect(api.resolve).toHaveBeenCalledWith(1, { choice: 'CORRECTED', correctionRef: 'ADJ-1' })
  })

  it('shows no values or actions when the user may not see the record', async () => {
    const wrapper = await open(
      fakeApi(
        clash({
          valuesHidden: true,
          label: null,
          deviceValues: null,
          serverValues: null,
          currentValues: null,
          currentVersion: null,
        }),
      ),
    )

    expect(wrapper.find('[data-test="hidden"]').text()).toBe(t.hidden)
    expect(wrapper.find('[data-test="compare"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="keep-server"]').exists()).toBe(false)
  })

  it('leaves out a field the computer did not send', async () => {
    const wrapper = await open(
      fakeApi(clash({ currentValues: { mobile: '0700000001', emergencyName: 'Someone' } })),
    )

    expect(wrapper.find('[data-test="take-emergencyName"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="compare"]').text()).not.toContain('Someone')
  })

  it('shows the server version of the clash once it is resolved', async () => {
    const api = fakeApi(
      clash({
        status: 'RESOLVED',
        resolution: 'KEEP_DEVICE',
        currentValues: { mobile: '0700000002' },
      }),
    )
    const wrapper = await open(api)

    const compare = wrapper.find('[data-test="compare"]').text()
    expect(compare).toContain('0700000001')
    expect(compare).toContain(t.atClash)
  })

  it('reloads and says so when the record changed meanwhile', async () => {
    const error = new ApiRequestError(409, UNKNOWN_ERROR)
    const api = fakeApi(clash(), { resolve: vi.fn().mockRejectedValue(error) })
    const wrapper = await open(api)

    await press(wrapper, 'keep-device')

    expect(wrapper.find('[data-test="error"]').text()).toContain(t.changed)
    expect(api.list).toHaveBeenCalledTimes(2)
    expect(api.get).toHaveBeenCalledTimes(2)
  })

  it('reads the clashes again after a held entry is decided', async () => {
    const api = fakeApi()
    const wrapper = await open(api)

    wrapper.findComponent(HeldEntries).vm.$emit('decided')
    await flushPromises()

    expect(api.list).toHaveBeenCalledTimes(2)
  })
})

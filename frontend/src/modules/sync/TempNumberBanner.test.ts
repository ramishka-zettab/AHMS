import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi, type Mock } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { createAppI18n } from '../../core/i18n'
import TempNumberBanner from './TempNumberBanner.vue'
import type { TempNumberMapping, TempNumbersApi } from './tempNumberApi'

const mapping: TempNumberMapping = {
  id: 7,
  deviceId: 'REC1',
  docType: 'PATIENT',
  tempNumber: 'TMP-REC1-0001',
  permanentNumber: 'PID000123',
  mappedAt: '2026-12-20T08:00:00Z',
  reissuedAt: null,
}

type FakeApi = { pending: Mock; markReissued: Mock }

function fakeApi(overrides: Partial<FakeApi> = {}): FakeApi {
  return {
    pending: vi.fn().mockResolvedValue([mapping]),
    markReissued: vi.fn().mockResolvedValue(undefined),
    ...overrides,
  }
}

async function mountBanner(api: FakeApi, canReissue = true, locale: 'en' | 'si' | 'ta' = 'en') {
  const wrapper = mount(TempNumberBanner, {
    props: { api: api as unknown as TempNumbersApi, permanentNumber: 'PID000123', canReissue },
    global: { plugins: [createAppVuetify(), createAppI18n(locale)] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

describe('TempNumberBanner', () => {
  it('shows the temporary and the permanent number while documents are not reissued', async () => {
    const api = fakeApi()
    const wrapper = await mountBanner(api)

    expect(api.pending).toHaveBeenCalledWith('PID000123')
    const text = wrapper.get('[data-test="temp-number"]').text()
    expect(text).toContain('TMP-REC1-0001')
    expect(text).toContain('PID000123')
  })

  it('shows nothing when no temporary number is waiting', async () => {
    const wrapper = await mountBanner(fakeApi({ pending: vi.fn().mockResolvedValue([]) }))

    expect(wrapper.find('[data-test="temp-number-banner"]').exists()).toBe(false)
  })

  it('marks the documents reissued and then hides the banner', async () => {
    const api = fakeApi()
    api.pending.mockResolvedValueOnce([mapping]).mockResolvedValueOnce([])
    const wrapper = await mountBanner(api)

    await wrapper.get('[data-test="reissued"]').trigger('click')
    await flushPromises()

    expect(api.markReissued).toHaveBeenCalledWith(7)
    expect(wrapper.find('[data-test="temp-number-banner"]').exists()).toBe(false)
  })

  it('has no reissue button for a user who may not reissue', async () => {
    const wrapper = await mountBanner(fakeApi(), false)

    expect(wrapper.find('[data-test="reissued"]').exists()).toBe(false)
  })

  it('says so when the update fails and keeps the banner', async () => {
    const api = fakeApi({ markReissued: vi.fn().mockRejectedValue(new Error('x')) })
    const wrapper = await mountBanner(api)

    await wrapper.get('[data-test="reissued"]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="temp-number"]').exists()).toBe(true)
  })

  it('says so when the list cannot be loaded', async () => {
    const wrapper = await mountBanner(
      fakeApi({ pending: vi.fn().mockRejectedValue(new Error('x')) }),
    )

    expect(wrapper.find('[data-test="error"]').exists()).toBe(true)
  })

  it.each(['si', 'ta'] as const)('is written in %s too', async (locale) => {
    const wrapper = await mountBanner(fakeApi(), true, locale)

    expect(wrapper.get('[data-test="temp-number"]').text()).toContain('TMP-REC1-0001')
    expect(wrapper.get('[data-test="temp-number"]').text()).not.toContain('tempNumber.')
  })
})

import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { describe, expect, it, vi } from 'vitest'
import { createAppI18n } from '../../core/i18n'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError } from '../../core/http/apiError'
import type { ReferenceDataApi } from './api'
import ReferenceDataAdminPage from './ReferenceDataAdminPage.vue'
import type { RefList } from './types'

const titles: RefList = {
  key: 'title',
  name: 'Titles',
  items: [
    { code: 'MR', labels: { en: 'Mr', si: null, ta: null }, sortOrder: 10, active: true },
    { code: 'OLD', labels: { en: 'Old', si: null, ta: null }, sortOrder: 20, active: false },
  ],
}

function fakeApi(overrides: Partial<ReferenceDataApi> = {}) {
  return {
    getList: vi.fn(),
    getAllForAdmin: vi.fn().mockResolvedValue({ version: 'v1', lists: [titles] }),
    addItem: vi.fn().mockResolvedValue({}),
    updateItem: vi.fn().mockResolvedValue({}),
    ...overrides,
  } as unknown as ReferenceDataApi & Record<string, ReturnType<typeof vi.fn>>
}

async function mountPage(api: ReferenceDataApi) {
  const wrapper = mount(ReferenceDataAdminPage, {
    props: { api },
    global: { plugins: [createPinia(), createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

describe('reference data admin page', () => {
  it('shows every item including deactivated ones', async () => {
    const wrapper = await mountPage(fakeApi())
    const rows = wrapper.findAll('[data-test="items"] tbody tr')
    expect(rows).toHaveLength(2)
    expect(rows[1].classes()).toContain('inactive')
  })

  it('adds an item with the typed code and labels', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await wrapper.get('[data-test="code"] input').setValue('MISS')
    await wrapper.get('[data-test="label-en"] input').setValue('Miss')
    await wrapper.get('[data-test="label-si"] input').setValue('')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(api.addItem).toHaveBeenCalledWith('title', 'MISS', {
      labels: { en: 'Miss', si: null, ta: null },
      sortOrder: null,
    })
  })

  it('does not allow saving a code in lower case', async () => {
    const wrapper = await mountPage(fakeApi())
    await wrapper.get('[data-test="code"] input').setValue('miss')
    await wrapper.get('[data-test="label-en"] input').setValue('Miss')
    expect(wrapper.get('[data-test="save"]').attributes('disabled')).toBeDefined()
  })

  it('deactivates an item instead of deleting it', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await wrapper.findAll('[data-test="toggle"]')[0].trigger('click')
    await flushPromises()
    expect(api.updateItem).toHaveBeenCalledWith('title', 'MR', {
      labels: titles.items[0].labels,
      sortOrder: 10,
      active: false,
    })
  })

  it('shows a message when the code already exists', async () => {
    const api = fakeApi({
      addItem: vi.fn().mockRejectedValue(
        new ApiRequestError(409, {
          code: 'CONFLICT',
          messageKey: 'x',
          fieldErrors: [],
          traceId: 't',
        }),
      ),
    })
    const wrapper = await mountPage(api)
    await wrapper.get('[data-test="code"] input').setValue('MR')
    await wrapper.get('[data-test="label-en"] input').setValue('Mr')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.get('[data-test="error"]').text()).toContain('already exists')
  })
})

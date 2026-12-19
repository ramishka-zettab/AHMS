import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory } from 'vue-router'
import App from '../../app/App.vue'
import { createAppRouter } from '../../app/router'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { createAppI18n, messages } from '../../core/i18n'
import type { AuditEntry } from './auditApi'

const api = vi.hoisted(() => ({
  search: vi.fn(),
  chainStatus: vi.fn(),
  exportCsv: vi.fn(),
}))
vi.mock('./auditApi', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./auditApi')>()),
  useAuditApi: () => api,
}))

const ENTRY: AuditEntry = {
  id: 7,
  at: '2026-12-19T04:00:00Z',
  userId: 'admin-1',
  deviceId: 'device-xyz',
  ipAddress: '10.0.0.5',
  action: 'PATIENT_UPDATED',
  entity: 'patient',
  entityId: 'P-42',
  beforeHash: 'aaaa1111',
  afterHash: 'bbbb2222',
  details: '{"field":"phone"}',
}
const pageOf = (items: AuditEntry[], totalPages = 1) => ({
  items,
  page: 0,
  size: 20,
  totalItems: items.length,
  totalPages,
})

async function mountAudit(permissions: string[] = ['audit.view']) {
  const pinia = createPinia()
  const router = createAppRouter(createMemoryHistory())
  // Signed in (AHMS-153): the guard sends anyone else to the sign-in page.
  const auth = useAuthStore(pinia)
  auth.accessToken = 'test-access'
  auth.permissions = permissions
  const wrapper = mount(App, {
    global: { plugins: [pinia, createAppVuetify(), createAppI18n('en'), router] },
    attachTo: document.body,
  })
  router.push('/admin/audit')
  await router.isReady()
  await flushPromises()
  return { wrapper, router }
}

describe('audit log screen', () => {
  beforeEach(() => {
    document.body.innerHTML = ''
    api.search.mockReset().mockResolvedValue(pageOf([ENTRY]))
    api.chainStatus
      .mockReset()
      .mockResolvedValue({ intact: true, rowsChecked: 12, firstBrokenId: null })
    api.exportCsv.mockReset().mockResolvedValue(new Blob(['id']))
  })

  it('refuses a user without audit.view', async () => {
    const { router } = await mountAudit([])
    expect(router.currentRoute.value.name).toBe('no-access')
    expect(api.search).not.toHaveBeenCalled()
  })

  it('shows the menu entry only with audit.view', async () => {
    expect((await mountAudit()).wrapper.text()).toContain(messages.en.menu.audit)
    document.body.innerHTML = ''
    expect((await mountAudit([])).wrapper.text()).not.toContain(messages.en.menu.audit)
  })

  it('lists when, user, action, record and before/after', async () => {
    const { wrapper } = await mountAudit()
    const row = wrapper.get('[data-test="audit-row"]').text()
    expect(row).toContain('admin-1')
    expect(row).toContain('PATIENT_UPDATED')
    expect(row).toContain('patient')
    expect(row).toContain('P-42')
    expect(row).toContain('aaaa1111')
    expect(row).toContain('bbbb2222')
    expect(row).toContain('2026')
    expect(api.search).toHaveBeenCalledWith({}, 0, 20)
  })

  it('shows the chain as OK', async () => {
    const { wrapper } = await mountAudit()
    expect(wrapper.get('[data-test="chain-status"]').text()).toContain('12')
    expect(wrapper.get('[data-test="chain-status"]').text()).toContain(
      messages.en.audit.chainOk.split('{')[0].trim(),
    )
  })

  it('shows the first broken row when the chain is broken', async () => {
    api.chainStatus.mockResolvedValue({ intact: false, rowsChecked: 5, firstBrokenId: 4 })
    const { wrapper } = await mountAudit()
    const status = wrapper.get('[data-test="chain-status"]')
    expect(status.text()).toContain('4')
    expect(status.attributes('data-intact')).toBe('false')
  })

  it('searches by user, text and date range', async () => {
    const { wrapper } = await mountAudit()
    await wrapper.get('[data-test="filter-user"] input').setValue('admin-1')
    await wrapper.get('[data-test="filter-q"] input').setValue('PATIENT')
    await wrapper.get('[data-test="filter-from"] input').setValue('2026-12-19')
    await wrapper.get('[data-test="filter-to"] input').setValue('2026-12-19')
    await wrapper.get('[data-test="audit-search"]').trigger('click')
    await flushPromises()
    expect(api.search).toHaveBeenLastCalledWith(
      {
        userId: 'admin-1',
        q: 'PATIENT',
        from: '2026-12-18T18:30:00.000Z',
        to: '2026-12-19T18:30:00.000Z',
      },
      0,
      20,
    )
  })

  it('opens the detail with the device and address', async () => {
    const { wrapper } = await mountAudit()
    await wrapper.get('[data-test="audit-row"]').trigger('click')
    await flushPromises()
    const detail = document.body.querySelector('[data-test="audit-detail"]')
    expect(detail?.textContent).toContain('device-xyz')
    expect(detail?.textContent).toContain('10.0.0.5')
    expect(detail?.textContent).toContain('{"field":"phone"}')
    wrapper.unmount()
  })

  it('exports with the current filters', async () => {
    URL.createObjectURL = vi.fn(() => 'blob:x')
    URL.revokeObjectURL = vi.fn()
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    const { wrapper } = await mountAudit()
    await wrapper.get('[data-test="filter-q"] input').setValue('LOGIN')
    await wrapper.get('[data-test="audit-export"]').trigger('click')
    await flushPromises()
    expect(api.exportCsv).toHaveBeenCalledWith({ q: 'LOGIN' })
    expect(URL.createObjectURL).toHaveBeenCalled()
    expect(click).toHaveBeenCalled()
  })

  it('shows an empty message and an error message', async () => {
    api.search.mockResolvedValue(pageOf([]))
    const { wrapper } = await mountAudit()
    expect(wrapper.text()).toContain(messages.en.audit.empty)
    api.search.mockRejectedValue(new Error('x'))
    await wrapper.get('[data-test="audit-search"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain(messages.en.error.unknown)
  })
})

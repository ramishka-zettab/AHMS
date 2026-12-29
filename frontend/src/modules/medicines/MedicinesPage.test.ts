import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { useAuthStore } from '../../core/auth/authStore'
import { createAppI18n } from '../../core/i18n'
import type { ReferenceDataApi } from '../reference-data/api'
import type { MedicinesApi } from './api'
import MedicinesPage from './MedicinesPage.vue'
import type { ImportReport, Medicine } from './types'

const syrup: Medicine = {
  id: 5,
  code: 'MED-001',
  nameEn: 'Sample syrup',
  nameSi: null,
  nameTa: null,
  nameSanskrit: null,
  formCode: 'SYRUP',
  rxOnly: false,
  containsMetal: false,
  visha: false,
  externalOnly: false,
  boughtUnit: 'CARTON',
  boughtFactor: 12,
  baseUnit: 'BOTTLE',
  dispensedUnit: 'BOTTLE',
  dispensedFactor: 1,
  costPrice: 100,
  salePrice: 120,
  reorderLevel: 5,
  active: true,
  formLocked: false,
  lockVersion: 3,
}

const report = (overrides: Partial<ImportReport> = {}): ImportReport => ({
  rowsRead: 2,
  rowsOk: 1,
  imported: 0,
  unknownColumns: [],
  missingColumns: [],
  rejected: [{ row: 3, issues: [{ field: 'nameEn', messageKey: 'validation.duplicateName' }] }],
  ...overrides,
})

function fakeApi(overrides: Partial<MedicinesApi> = {}) {
  return {
    list: vi.fn().mockResolvedValue({ items: [syrup], page: 0, totalPages: 1 }),
    add: vi.fn().mockResolvedValue(syrup),
    change: vi.fn().mockResolvedValue(syrup),
    checkImport: vi.fn().mockResolvedValue(report()),
    importFile: vi.fn().mockResolvedValue(report({ imported: 1 })),
    checkStock: vi.fn().mockResolvedValue(
      report({
        rejected: [{ row: 3, issues: [{ field: 'batchNo', messageKey: 'validation.lotExists' }] }],
      }),
    ),
    importStock: vi.fn().mockResolvedValue(report({ imported: 1 })),
    ...overrides,
  } as unknown as MedicinesApi
}

const item = (code: string, en: string) => ({
  code,
  labels: { en, si: null, ta: null },
  sortOrder: 10,
  active: true,
})

const refApi = (forms = [item('SYRUP', 'Syrup')]) =>
  ({
    getList: vi.fn().mockImplementation((key: string) =>
      Promise.resolve({
        key,
        name: key,
        items:
          key === 'medicine_form' ? forms : [item('BOTTLE', 'Bottle'), item('CARTON', 'Carton')],
      }),
    ),
  }) as unknown as ReferenceDataApi

async function mountPage(api: MedicinesApi, refs = refApi(), permissions = ['inventory.receive']) {
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().permissions = permissions
  const wrapper = mount(MedicinesPage, {
    props: { api, refApi: refs },
    global: { plugins: [pinia, createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

type Page = Awaited<ReturnType<typeof mountPage>>
const find = (wrapper: Page, testId: string) => wrapper.find(`[data-test="${testId}"]`)
const click = async (wrapper: Page, testId: string) => {
  await find(wrapper, testId).trigger('click')
  await flushPromises()
}
const submit = async (wrapper: Page) => {
  await find(wrapper, 'medicine-form').trigger('submit')
  await flushPromises()
}
const chooseFile = async (wrapper: Page) => {
  const file = new File(['name_en'], 'list.csv')
  const input = find(wrapper, 'file')
  Object.defineProperty(input.element, 'files', { value: [file], configurable: true })
  await input.trigger('change')
  return file
}

afterEach(() => {
  vi.restoreAllMocks()
  document.body.innerHTML = ''
})

describe('medicines page', () => {
  it('lists medicines and filters by form from the first page', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    expect(find(wrapper, 'medicine-5').text()).toContain('MED-001')
    expect(find(wrapper, 'medicine-5').text()).toContain('Syrup')
    await find(wrapper, 'filter-form').setValue('SYRUP')
    await flushPromises()
    expect(api.list).toHaveBeenLastCalledWith('SYRUP', 0)
  })

  it('adds a medicine with every safety flag as answered, and none preselected', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await click(wrapper, 'add')
    expect((find(wrapper, 'visha').element as HTMLSelectElement).value).toBe('')
    await find(wrapper, 'nameEn').setValue(' New syrup ')
    await find(wrapper, 'formCode').setValue('SYRUP')
    await find(wrapper, 'boughtUnit').setValue('CARTON')
    await find(wrapper, 'baseUnit').setValue('BOTTLE')
    await find(wrapper, 'boughtFactor').setValue('12')
    await find(wrapper, 'costPrice').setValue('100.25')
    await find(wrapper, 'rxOnly').setValue('YES')
    await submit(wrapper)
    expect(api.add).toHaveBeenCalledWith(
      expect.objectContaining({
        nameEn: 'New syrup',
        boughtFactor: '12',
        costPrice: '100.25',
        salePrice: null,
        rxOnly: true,
        visha: null,
        lockVersion: null,
      }),
    )
  })

  it('shows the server message under the field and keeps what was typed', async () => {
    const refused = new ApiRequestError(400, {
      ...UNKNOWN_ERROR,
      fieldErrors: [{ field: 'salePrice', messageKey: 'validation.priceBelowCost' }],
    })
    const wrapper = await mountPage(fakeApi({ change: vi.fn().mockRejectedValue(refused) }))
    await click(wrapper, 'edit-5')
    await find(wrapper, 'salePrice').setValue('1')
    await submit(wrapper)
    expect(wrapper.text()).toContain('The selling price is below the cost.')
    expect((find(wrapper, 'salePrice').element as HTMLInputElement).value).toBe('1')
  })

  it('brings a refused save into view, and Cancel clears the message', async () => {
    const scrolled = vi.fn()
    Element.prototype.scrollIntoView = scrolled
    const refused = new ApiRequestError(400, {
      ...UNKNOWN_ERROR,
      fieldErrors: [{ field: 'nameEn', messageKey: 'validation.duplicateName' }],
    })
    const wrapper = await mountPage(fakeApi({ change: vi.fn().mockRejectedValue(refused) }))
    await click(wrapper, 'edit-5')
    await submit(wrapper)
    expect(scrolled).toHaveBeenCalled()
    await click(wrapper, 'cancel')
    expect(find(wrapper, 'error').exists()).toBe(false)
  })

  it('reloads after a conflict, so the next edit starts from the current record', async () => {
    const conflict = new ApiRequestError(409, UNKNOWN_ERROR)
    const api = fakeApi({ change: vi.fn().mockRejectedValue(conflict) })
    const wrapper = await mountPage(api)
    await click(wrapper, 'edit-5')
    await submit(wrapper)
    expect(api.list).toHaveBeenCalledTimes(2)
    expect(find(wrapper, 'medicine-form').exists()).toBe(false)
    expect(find(wrapper, 'error').text()).toContain('Someone else changed this.')
  })

  it('still shows a form or unit that has since been deactivated', async () => {
    const old = { ...syrup, formCode: 'OLD_FORM', baseUnit: 'OLD_UNIT' }
    const api = fakeApi({
      list: vi.fn().mockResolvedValue({ items: [old], page: 0, totalPages: 1 }),
    })
    const wrapper = await mountPage(api)
    await click(wrapper, 'edit-5')
    expect((find(wrapper, 'formCode').element as HTMLSelectElement).value).toBe('OLD_FORM')
    expect((find(wrapper, 'baseUnit').element as HTMLSelectElement).value).toBe('OLD_UNIT')
  })

  it('does not send a number that is not a number', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await click(wrapper, 'edit-5')
    await find(wrapper, 'costPrice').setValue('1,000')
    await submit(wrapper)
    expect(api.change).not.toHaveBeenCalled()
  })

  it('locks the form of a used medicine and always the base unit of a saved one', async () => {
    const used = { ...syrup, formLocked: true }
    const api = fakeApi({
      list: vi.fn().mockResolvedValue({ items: [used], page: 0, totalPages: 1 }),
    })
    const wrapper = await mountPage(api)
    await click(wrapper, 'edit-5')
    expect((find(wrapper, 'formCode').element as HTMLSelectElement).disabled).toBe(true)
    expect((find(wrapper, 'baseUnit').element as HTMLSelectElement).disabled).toBe(true)
    await submit(wrapper)
    expect(api.change).toHaveBeenCalledWith(5, expect.objectContaining({ lockVersion: 3 }))
  })

  it('says an administrator must add the forms first', async () => {
    const wrapper = await mountPage(fakeApi(), refApi([]))
    expect(find(wrapper, 'no-forms').exists()).toBe(true)
  })

  it('checks a file, shows the rejected rows, then imports on confirmation', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await click(wrapper, 'start-import')
    const file = await chooseFile(wrapper)
    await click(wrapper, 'check')
    expect(api.checkImport).toHaveBeenCalledWith(file)
    expect(api.importFile).not.toHaveBeenCalled()
    expect(find(wrapper, 'import').text()).toContain(
      'name_si, name_ta, name_sanskrit, dispensed_factor',
    )
    expect(find(wrapper, 'report').text()).toContain('3')
    expect(find(wrapper, 'report').text()).toContain('Another medicine has this name.')
    await click(wrapper, 'confirm-import')
    expect(api.importFile).toHaveBeenCalledWith(file)
    expect(api.list).toHaveBeenCalledTimes(2)
    expect(find(wrapper, 'confirm-import').exists()).toBe(false)
  })

  it('offers no import when no row is good, and forgets the report with a new file', async () => {
    const api = fakeApi({ checkImport: vi.fn().mockResolvedValue(report({ rowsOk: 0 })) })
    const wrapper = await mountPage(api)
    await click(wrapper, 'start-import')
    await chooseFile(wrapper)
    await click(wrapper, 'check')
    expect((find(wrapper, 'confirm-import').element as HTMLButtonElement).disabled).toBe(true)
    await chooseFile(wrapper)
    expect(find(wrapper, 'report').exists()).toBe(false)
  })

  it('says when the file is too large', async () => {
    const tooLarge = new ApiRequestError(413, UNKNOWN_ERROR)
    const wrapper = await mountPage(fakeApi({ checkImport: vi.fn().mockRejectedValue(tooLarge) }))
    await click(wrapper, 'start-import')
    await chooseFile(wrapper)
    await click(wrapper, 'check')
    expect(find(wrapper, 'import-error').text()).toContain('The file is too large.')
  })

  it('checks and imports opening stock with its own columns', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await click(wrapper, 'start-stock')
    expect(find(wrapper, 'import').text()).toContain(
      'name_en, batch_no, expiry_date, quantity, unit',
    )
    const file = await chooseFile(wrapper)
    await click(wrapper, 'check')
    expect(api.checkStock).toHaveBeenCalledWith(file)
    expect(find(wrapper, 'report').text()).toContain(
      'Batch number: This batch is already in stock.',
    )
    await click(wrapper, 'confirm-import')
    expect(api.importStock).toHaveBeenCalledWith(file)
    expect(api.importFile).not.toHaveBeenCalled()
    expect(find(wrapper, 'report').text()).toContain('Stock batches added: 1')
  })

  it('forgets the chosen file when switching between the two imports', async () => {
    const wrapper = await mountPage(fakeApi())
    await click(wrapper, 'start-import')
    await chooseFile(wrapper)
    await click(wrapper, 'check')
    await click(wrapper, 'start-stock')
    expect(find(wrapper, 'report').exists()).toBe(false)
  })

  it('offers opening stock only to someone who may receive stock', async () => {
    const wrapper = await mountPage(fakeApi(), refApi(), [])
    expect(find(wrapper, 'start-stock').exists()).toBe(false)
  })

  it('cannot change anything offline', async () => {
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const wrapper = await mountPage(fakeApi())
    expect(find(wrapper, 'offline').exists()).toBe(true)
    expect((find(wrapper, 'add').element as HTMLButtonElement).disabled).toBe(true)
    expect((find(wrapper, 'start-import').element as HTMLButtonElement).disabled).toBe(true)
  })
})

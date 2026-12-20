import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppI18n, messages } from '../../core/i18n'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import type { NumberSequencesApi } from './api'
import NumberSequencesPage from './NumberSequencesPage.vue'
import { PREVIEW_DELAY_MS, type NumberSequenceInfo } from './types'

const patient: NumberSequenceInfo = {
  docType: 'PATIENT',
  name: 'Patient number',
  format: 'PID{NNNNNN}',
  reset: 'NEVER',
  lastValue: 41,
  next: 'PID000042',
}
const invoice: NumberSequenceInfo = {
  docType: 'INVOICE',
  name: 'Invoice number',
  format: 'INV-{YYYY}-{NNNNNN}',
  reset: 'YEARLY',
  lastValue: 7,
  next: 'INV-2026-000008',
}

function badFormat(messageKey: string) {
  return new ApiRequestError(400, {
    ...UNKNOWN_ERROR,
    code: 'VALIDATION_FAILED',
    messageKey: 'error.validation',
    fieldErrors: [{ field: 'format', messageKey }],
  })
}

function fakeApi(overrides: Partial<NumberSequencesApi> = {}) {
  return {
    list: vi.fn().mockResolvedValue([patient, invoice]),
    changeFormat: vi.fn().mockResolvedValue(patient),
    preview: vi.fn().mockResolvedValue({ next: 'PID000042' }),
    ...overrides,
  } as unknown as NumberSequencesApi & Record<string, ReturnType<typeof vi.fn>>
}

async function mountPage(api: NumberSequencesApi) {
  const wrapper = mount(NumberSequencesPage, {
    props: { api },
    global: { plugins: [createPinia(), createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

async function startEdit(wrapper: Awaited<ReturnType<typeof mountPage>>, row = 0) {
  await wrapper.findAll('[data-test="edit"]')[row].trigger('click')
  await flushPromises()
}

/** Types into the format field, then waits out the preview delay. */
async function typeFormat(wrapper: Awaited<ReturnType<typeof mountPage>>, text: string) {
  await wrapper.get('[data-test="format"] input').setValue(text)
  await vi.advanceTimersByTimeAsync(PREVIEW_DELAY_MS)
}

afterEach(() => {
  vi.useRealTimers()
  document.body.innerHTML = ''
})

describe('number sequences page', () => {
  it('lists every document type with its format, reset rule, last value and next number', async () => {
    const wrapper = await mountPage(fakeApi())
    const rows = wrapper.findAll('[data-test="sequences"] tbody tr')
    expect(rows).toHaveLength(2)
    const first = rows[0].text()
    expect(first).toContain('Patient number')
    expect(first).toContain('PID{NNNNNN}')
    expect(first).toContain('41')
    expect(first).toContain('PID000042')
    expect(rows[1].text()).toContain(messages.en.numberSequences.resetRule.YEARLY)
  })

  it('shows the reset rule as text and offers no counter input when editing', async () => {
    const wrapper = await mountPage(fakeApi())
    await startEdit(wrapper, 1)
    expect(wrapper.get('[data-test="reset-rule"]').text()).toBe(
      messages.en.numberSequences.resetRule.YEARLY,
    )
    expect(wrapper.find('[data-test="reset-rule"] input').exists()).toBe(false)
    const inputs = wrapper.findAll('[data-test="editor"] input')
    expect(inputs).toHaveLength(1)
    expect((inputs[0].element as HTMLInputElement).value).toBe('INV-{YYYY}-{NNNNNN}')
    expect(inputs[0].attributes('maxlength')).toBe('60')
  })

  it('asks the server for a preview after the typing pause and shows the next number', async () => {
    const api = fakeApi({
      preview: vi.fn().mockResolvedValue({ next: 'PID0042' }),
    } as Partial<NumberSequencesApi>)
    const wrapper = await mountPage(api)
    await startEdit(wrapper)
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    await wrapper.get('[data-test="format"] input').setValue('PID{NNNN}')
    await vi.advanceTimersByTimeAsync(PREVIEW_DELAY_MS - 1)
    expect(api.preview).not.toHaveBeenCalled()
    await vi.advanceTimersByTimeAsync(1)
    expect(api.preview).toHaveBeenCalledExactlyOnceWith('PATIENT', 'PID{NNNN}')
    await flushPromises()
    expect(wrapper.get('[data-test="preview"]').text()).toContain('PID0042')
  })

  it('shows the translated server error when the preview is rejected', async () => {
    const api = fakeApi({
      preview: vi.fn().mockRejectedValue(badFormat('validation.NumberFormatYearRequired')),
    } as Partial<NumberSequencesApi>)
    const wrapper = await mountPage(api)
    await startEdit(wrapper, 1)
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    await typeFormat(wrapper, 'INV-{NNNNNN}')
    await flushPromises()
    expect(wrapper.get('[data-test="format"]').text()).toContain(
      'A number that restarts every year needs {YYYY} in the format.',
    )
  })

  it('ignores a preview answer that arrives after a newer one', async () => {
    let answerFirst: (value: { next: string }) => void = () => {}
    const preview = vi
      .fn()
      .mockImplementationOnce(() => new Promise((resolve) => (answerFirst = resolve)))
      .mockResolvedValueOnce({ next: 'NEWER' })
    const wrapper = await mountPage(fakeApi({ preview } as Partial<NumberSequencesApi>))
    await startEdit(wrapper)
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    await typeFormat(wrapper, 'A{NNN}')
    await typeFormat(wrapper, 'B{NNN}')
    await flushPromises()
    answerFirst({ next: 'OLDER' })
    await flushPromises()
    expect(wrapper.get('[data-test="preview"]').text()).toContain('NEWER')
    expect(wrapper.get('[data-test="preview"]').text()).not.toContain('OLDER')
  })

  it('drops a pending preview when the original format is typed back', async () => {
    const api = fakeApi({
      preview: vi.fn().mockResolvedValue({ next: 'STALE' }),
    } as Partial<NumberSequencesApi>)
    const wrapper = await mountPage(api)
    await startEdit(wrapper)
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    const input = wrapper.get('[data-test="format"] input')
    await input.setValue('PID{NNNN}')
    await vi.advanceTimersByTimeAsync(PREVIEW_DELAY_MS - 1)
    await input.setValue(patient.format)
    await vi.advanceTimersByTimeAsync(PREVIEW_DELAY_MS * 2)
    await flushPromises()
    expect(api.preview).not.toHaveBeenCalled()
    expect(wrapper.get('[data-test="preview"]').text()).toContain(patient.next)
    expect(wrapper.get('[data-test="preview"]').text()).not.toContain('STALE')
  })

  it('clears a preview error when the original format is typed back', async () => {
    const api = fakeApi({
      preview: vi.fn().mockRejectedValue(badFormat('validation.NumberFormatYearRequired')),
    } as Partial<NumberSequencesApi>)
    const wrapper = await mountPage(api)
    await startEdit(wrapper, 1)
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    await typeFormat(wrapper, 'INV-{NNNNNN}')
    await flushPromises()
    const yearError = 'A number that restarts every year needs {YYYY} in the format.'
    expect(wrapper.get('[data-test="format"]').text()).toContain(yearError)
    await wrapper.get('[data-test="format"] input').setValue(invoice.format)
    await flushPromises()
    expect(wrapper.get('[data-test="format"]').text()).not.toContain(yearError)
    expect(wrapper.get('[data-test="preview"]').text()).toContain(invoice.next)
  })

  it('saves the new format and reloads the list', async () => {
    const api = fakeApi()
    const wrapper = await mountPage(api)
    await startEdit(wrapper)
    await wrapper.get('[data-test="format"] input').setValue('P{NNNNN}')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(api.changeFormat).toHaveBeenCalledExactlyOnceWith('PATIENT', 'P{NNNNN}')
    expect(api.list).toHaveBeenCalledTimes(2)
    expect(wrapper.find('[data-test="editor"]').exists()).toBe(false)
  })

  it('keeps Save off while the format is empty or unchanged', async () => {
    const wrapper = await mountPage(fakeApi())
    await startEdit(wrapper)
    expect(wrapper.get('[data-test="save"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="format"] input').setValue('')
    expect(wrapper.get('[data-test="save"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="format"] input').setValue('X{NNN}')
    expect(wrapper.get('[data-test="save"]').attributes('disabled')).toBeUndefined()
  })

  it('shows the translated field error when saving is rejected and stays in edit mode', async () => {
    const api = fakeApi({
      changeFormat: vi.fn().mockRejectedValue(badFormat('validation.NumberFormatCounter')),
    } as Partial<NumberSequencesApi>)
    const wrapper = await mountPage(api)
    await startEdit(wrapper)
    await wrapper.get('[data-test="format"] input').setValue('PID')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.get('[data-test="format"]').text()).toContain(
      'The format needs exactly one counter, written as {NNN} with 3 to 12 N letters.',
    )
    expect(wrapper.find('[data-test="editor"]').exists()).toBe(true)
    expect(api.list).toHaveBeenCalledTimes(1)
  })

  it('shows a translated message when the list cannot be loaded', async () => {
    const api = fakeApi({
      list: vi.fn().mockRejectedValue(new ApiRequestError(403, UNKNOWN_ERROR)),
    } as Partial<NumberSequencesApi>)
    const wrapper = await mountPage(api)
    expect(wrapper.get('[data-test="error"]').text()).toBe(messages.en.error.http['403'])
  })
})

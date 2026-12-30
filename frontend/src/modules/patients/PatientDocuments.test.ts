import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError, NETWORK_ERROR, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { testUser } from '../../test/mountApp'
import { createPatientsApi, type PatientDocumentList, type PatientsApi } from './api'
import PatientDocuments from './PatientDocuments.vue'

const t = messages.en.patients.documents
const BOTH = ['patient.view', 'patient.document.view', 'patient.document.upload']

const list = (over: Partial<PatientDocumentList['documents']> = {}): PatientDocumentList => ({
  maxSizeMb: 1,
  documents: {
    items: [
      {
        id: 5,
        name: 'Lab report.pdf',
        contentType: 'application/pdf',
        sizeBytes: 204800,
        uploadedAt: '2026-12-01T04:30:00Z',
        uploadedBy: 'Sample Clerk',
      },
    ],
    page: 0,
    size: 20,
    totalItems: 1,
    totalPages: 1,
    ...over,
  },
})

function fakeApi(over: Partial<Record<keyof PatientsApi, unknown>> = {}) {
  return {
    documents: vi.fn().mockResolvedValue(list()),
    uploadDocument: vi.fn().mockResolvedValue({}),
    documentLink: vi.fn().mockResolvedValue({ url: 'http://files.test/x?sig=1', expiresAt: '' }),
    ...over,
  } as unknown as PatientsApi & Record<string, ReturnType<typeof vi.fn>>
}

async function mountCard(api: PatientsApi, permissions = BOTH) {
  const pinia = createPinia()
  useAuthStore(pinia).apply({
    accessToken: 'a',
    refreshToken: 'r',
    user: testUser({ permissions }),
  })
  const wrapper = mount(PatientDocuments, {
    props: { patientId: 7, api },
    global: { plugins: [pinia, createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

async function choose(wrapper: Awaited<ReturnType<typeof mountCard>>, file: File) {
  const input = wrapper.get<HTMLInputElement>('input[type="file"]')
  Object.defineProperty(input.element, 'files', { value: [file], configurable: true })
  await input.trigger('change')
  await flushPromises()
}

const failure = (status: number, body = UNKNOWN_ERROR) =>
  vi.fn().mockRejectedValue(new ApiRequestError(status, body))

enableAutoUnmount(afterEach)
afterEach(() => {
  document.body.innerHTML = ''
  vi.restoreAllMocks()
})

describe('patient documents', () => {
  it('lists name, uploader and size', async () => {
    const api = fakeApi()
    const wrapper = await mountCard(api)

    expect(api.documents).toHaveBeenCalledWith(7, 0)
    expect(wrapper.text()).toContain('Lab report.pdf')
    expect(wrapper.text()).toContain('Sample Clerk')
    expect(wrapper.text()).toContain('200 KB')
    expect(wrapper.text()).toContain(t.hint.replace('{max}', '1'))
  })

  it('says when there are none', async () => {
    const api = fakeApi({
      documents: vi.fn().mockResolvedValue(list({ items: [], totalItems: 0, totalPages: 0 })),
    })

    expect((await mountCard(api)).text()).toContain(t.empty)
  })

  it('has no upload without the upload permission', async () => {
    const wrapper = await mountCard(fakeApi(), ['patient.view', 'patient.document.view'])

    expect(wrapper.find('input[type="file"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="upload"]').exists()).toBe(false)
  })

  it('uploads the chosen file and reads the list again', async () => {
    const api = fakeApi()
    const wrapper = await mountCard(api)
    const file = new File(['%PDF-'], 'a.pdf', { type: 'application/pdf' })

    await choose(wrapper, file)

    expect(api.uploadDocument).toHaveBeenCalledWith(7, file)
    expect(api.documents).toHaveBeenCalledTimes(2)
  })

  it('refuses a file over the limit, or an empty one, without sending it', async () => {
    const api = fakeApi()
    const wrapper = await mountCard(api)

    await choose(wrapper, new File([new Uint8Array(1024 * 1024 + 1)], 'big.pdf'))
    expect(wrapper.text()).toContain(messages.en.validation.DocumentTooLarge)

    await choose(wrapper, new File([], 'empty.pdf'))
    expect(wrapper.text()).toContain(t.emptyFile)
    expect(api.uploadDocument).not.toHaveBeenCalled()
  })

  it.each([
    ['a wrong type', 400, messages.en.validation.DocumentType],
    ['a server that refuses the size', 413, messages.en.validation.DocumentTooLarge],
    ['storage that is down', 503, t.unavailable],
    ['a refused role', 403, messages.en.patients.noAccess],
  ])('explains %s', async (_, status, text) => {
    const body =
      status === 400
        ? {
            ...UNKNOWN_ERROR,
            fieldErrors: [{ field: 'file', messageKey: 'validation.DocumentType' }],
          }
        : UNKNOWN_ERROR
    const wrapper = await mountCard(fakeApi({ uploadDocument: failure(status, body) }))

    await choose(wrapper, new File(['x'], 'a.pdf'))

    expect(wrapper.get('[data-test="documents-error"]').text()).toContain(text)
  })

  it('reads the list again after a lost connection, as the upload may have arrived', async () => {
    const api = fakeApi({ uploadDocument: failure(0, NETWORK_ERROR) })
    const wrapper = await mountCard(api)

    await choose(wrapper, new File(['x'], 'a.pdf'))

    expect(api.documents).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain(messages.en.error.network)
  })

  it('downloads through a link asked for at that moment, without sending a referrer', async () => {
    const api = fakeApi()
    const clicked: HTMLAnchorElement[] = []
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
      this: HTMLAnchorElement,
    ) {
      clicked.push(this)
    })
    const wrapper = await mountCard(api)

    await wrapper.get('[data-test="download-5"]').trigger('click')
    await flushPromises()

    expect(api.documentLink).toHaveBeenCalledWith(7, 5)
    expect(clicked.map((a) => [a.href, a.rel])).toEqual([
      ['http://files.test/x?sig=1', 'noreferrer'],
    ])
    expect(document.querySelector('a[href^="http://files.test"]')).toBeNull()
  })

  it('disables upload and download when offline', async () => {
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const wrapper = await mountCard(fakeApi())

    expect(wrapper.text()).toContain(t.offline)
    expect(wrapper.get('[data-test="upload"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('[data-test="download-5"]').attributes('disabled')).toBeDefined()
  })

  it('sends the file as multipart and asks for a link with a POST', async () => {
    const client = {
      get: vi.fn().mockResolvedValue({ data: list() }),
      post: vi.fn().mockResolvedValue({ data: {} }),
    }
    const api = createPatientsApi(client as never)

    await api.documents(7, 1)
    await api.uploadDocument(7, new File(['x'], 'a.pdf'))
    await api.documentLink(7, 5)

    expect(client.get).toHaveBeenCalledWith('/api/v1/patients/7/documents', { params: { page: 1 } })
    const [url, body] = client.post.mock.calls[0] as [string, FormData]
    expect(url).toBe('/api/v1/patients/7/documents')
    expect((body.get('file') as File).name).toBe('a.pdf')
    expect(client.post.mock.calls[1]?.[0]).toBe('/api/v1/patients/7/documents/5/link')
  })
})

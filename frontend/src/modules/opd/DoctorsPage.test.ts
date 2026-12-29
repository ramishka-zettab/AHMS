import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import { createAppI18n, messages } from '../../core/i18n'
import { createAppVuetify } from '../../app/vuetify'
import { mountApp, testUser } from '../../test/mountApp'
import type { ReferenceDataApi } from '../reference-data/api'
import DoctorsPage from './DoctorsPage.vue'

const profile = {
  id: 5,
  userId: 50,
  name: 'Sample Doctor',
  registrationNumber: 'T-5',
  title: 'Physician',
  room: '2',
  genderCode: 'FEMALE',
  active: true,
  version: 2,
}

const referenceApi = {
  getList: vi.fn().mockResolvedValue({
    items: [
      { code: 'FEMALE', labels: { en: 'Female' }, sortOrder: 10, active: true },
      { code: 'OLD', labels: { en: 'Old value' }, sortOrder: 20, active: false },
    ],
  }),
} as unknown as ReferenceDataApi

function fakeApi(overrides: Record<string, unknown> = {}) {
  return {
    list: vi.fn().mockResolvedValue([profile]),
    users: vi.fn().mockResolvedValue([{ id: 60, name: 'Sample User' }]),
    create: vi.fn().mockResolvedValue(profile),
    update: vi.fn().mockResolvedValue(profile),
    ...overrides,
  }
}

async function open(api = fakeApi()) {
  const wrapper = mount(DoctorsPage, {
    props: { api, refApi: referenceApi },
    global: { plugins: [createAppVuetify(), createAppI18n('en')] },
    attachTo: document.body,
  })
  await flushPromises()
  return wrapper
}

const submit = async (wrapper: Awaited<ReturnType<typeof open>>) => {
  await wrapper.find('form').trigger('submit')
  await flushPromises()
}

afterEach(() => {
  document.body.innerHTML = ''
})

describe('doctor profiles', () => {
  it('lists each doctor with their details', async () => {
    const wrapper = await open()
    const row = wrapper.find('[data-test="doctor-5"]').text()
    for (const value of ['Sample Doctor', 'T-5', 'Physician', 'Female', 'Active'])
      expect(row).toContain(value)
    wrapper.unmount()
  })

  it('adds a profile for a chosen user', async () => {
    const api = fakeApi()
    const wrapper = await open(api)
    await wrapper.find('[data-test="add"]').trigger('click')
    await wrapper.find('[data-test="user"]').setValue('60')
    await wrapper.find('[data-test="registration"]').setValue(' T-6 ')
    await wrapper.find('[data-test="room"]').setValue('4')
    await submit(wrapper)
    expect(api.create).toHaveBeenCalledWith({
      userId: 60,
      registrationNumber: 'T-6',
      title: null,
      room: '4',
      genderCode: null,
      active: true,
    })
    expect(api.list).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('changes a profile and can make it inactive', async () => {
    const api = fakeApi()
    const wrapper = await open(api)
    await wrapper.find('[data-test="edit-5"]').trigger('click')
    expect(wrapper.find('[data-test="user"]').exists()).toBe(false)
    await wrapper.find('[data-test="active"]').setValue(false)
    await submit(wrapper)
    expect(api.update).toHaveBeenCalledWith(5, {
      registrationNumber: 'T-5',
      title: 'Physician',
      room: '2',
      genderCode: 'FEMALE',
      active: false,
      version: 2,
    })
    wrapper.unmount()
  })

  it('says when the user already has a profile, and shows field errors', async () => {
    const api = fakeApi({
      create: vi
        .fn()
        .mockRejectedValueOnce(new ApiRequestError(409, UNKNOWN_ERROR))
        .mockRejectedValueOnce(
          new ApiRequestError(400, {
            ...UNKNOWN_ERROR,
            fieldErrors: [{ field: 'registrationNumber', messageKey: 'validation.NotBlank' }],
          }),
        ),
    })
    const wrapper = await open(api)
    await wrapper.find('[data-test="add"]').trigger('click')
    await wrapper.find('[data-test="user"]').setValue('60')
    await submit(wrapper)
    expect(wrapper.find('[data-test="error"]').text()).toContain(messages.en.doctors.duplicate)
    await submit(wrapper)
    expect(wrapper.text()).toContain(messages.en.validation.NotBlank)
    wrapper.unmount()
  })

  it('says someone else saved first when a change conflicts', async () => {
    const api = fakeApi({
      update: vi.fn().mockRejectedValue(new ApiRequestError(409, UNKNOWN_ERROR)),
    })
    const wrapper = await open(api)
    await wrapper.find('[data-test="edit-5"]').trigger('click')
    await submit(wrapper)
    expect(wrapper.find('[data-test="error"]').text()).toContain(messages.en.error.http['409'])
    wrapper.unmount()
  })

  it('keeps a retired gender code readable on the profile that has it', async () => {
    const api = fakeApi({ list: vi.fn().mockResolvedValue([{ ...profile, genderCode: 'OLD' }]) })
    const wrapper = await open(api)
    expect(wrapper.find('[data-test="doctor-5"]').text()).toContain('Old value')
    await wrapper.find('[data-test="edit-5"]').trigger('click')
    const select = wrapper.find('[data-test="gender"]').element as HTMLSelectElement
    expect(select.value).toBe('OLD')
    expect(select.selectedOptions[0]?.textContent?.trim()).toBe('Old value')
    wrapper.unmount()
  })

  it('is closed to a user without user.manage', async () => {
    const { router } = await mountApp(
      '/admin/doctors',
      testUser({ permissions: ['appointment.manage'] }),
    )
    expect(router.currentRoute.value.name).toBe('no-access')
  })

  it('needs a connection', async () => {
    const { router } = await mountApp('/admin/doctors', testUser({ permissions: ['user.manage'] }))
    expect(router.currentRoute.value.meta.needsConnection).toBe(true)
  })
})

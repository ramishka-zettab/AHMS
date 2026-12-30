import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import { VCheckbox, VSelect, VTextField } from 'vuetify/components'
import { createAppVuetify } from '../../app/vuetify'
import { createAppI18n, messages } from '../../core/i18n'
import type { ReferenceDataApi } from '../reference-data/api'
import PrivacyConsent from './PrivacyConsent.vue'

const stored = vi.hoisted(() => ({ rules: undefined as unknown }))
vi.mock('../../core/offline/localStore', () => ({ getRecord: vi.fn(async () => stored.rules) }))

const t = messages.en.registration
const notice = (version: number, approved = false) => ({
  version,
  approved,
  text: { en: `English v${version}`, si: `සිංහල v${version}`, ta: `தமிழ் v${version}` },
})
const referenceApi = {
  getList: vi.fn().mockResolvedValue({ key: 'relationship', name: 'x', items: [] }),
} as unknown as ReferenceDataApi

async function mountConsent(props: Record<string, unknown> = {}) {
  const load = vi.fn().mockResolvedValue(notice(3))
  const wrapper = mount(PrivacyConsent, {
    props: { load, referenceApi, ...props },
    global: { plugins: [createAppVuetify(), createAppI18n('en')] },
  })
  await flushPromises()
  return wrapper
}

const text = (w: Awaited<ReturnType<typeof mountConsent>>) => w.find('[data-test="notice"]')
const versions = (w: Awaited<ReturnType<typeof mountConsent>>) =>
  w.emitted('update:noticeVersion')?.map(([v]) => v)
const labelled = (w: Awaited<ReturnType<typeof mountConsent>>, label: string) =>
  [VSelect, VCheckbox, VTextField]
    .flatMap((c) => w.findAllComponents(c))
    .some((c) => c.props('label') === label)

describe('PrivacyConsent', () => {
  it('shows the notice in the patient’s language, says it is a draft and records its version', async () => {
    const wrapper = await mountConsent({ language: 'SI' })

    expect(text(wrapper).text()).toBe('සිංහල v3')
    expect(text(wrapper).attributes('lang')).toBe('si')
    expect(wrapper.text()).toContain(t.noticeDraft)
    expect(versions(wrapper)).toEqual([3])
  })

  it('uses the screen’s language until the patient’s is chosen, and drops the draft mark once approved', async () => {
    const wrapper = await mountConsent({ load: vi.fn().mockResolvedValue(notice(2, true)) })

    expect(text(wrapper).text()).toBe('English v2')
    expect(wrapper.text()).not.toContain(t.noticeDraft)
  })

  it('shows the stored notice without a connection, without asking the server', async () => {
    stored.rules = { notice: notice(1) }
    const load = vi.fn()
    const wrapper = await mountConsent({ load, offline: true })

    expect(load).not.toHaveBeenCalled()
    expect(text(wrapper).text()).toBe('English v1')
    expect(versions(wrapper)).toEqual([1])
  })

  it('says so when there is no notice to show, and records no version', async () => {
    stored.rules = undefined
    const wrapper = await mountConsent({
      load: vi.fn().mockRejectedValue(new Error('no answer')),
      noticeVersion: 7,
    })

    expect(wrapper.text()).toContain(t.noticeUnavailable)
    expect(versions(wrapper)).toEqual([null])
  })

  it('unticks “signed” when the wording on screen is not the one that was ticked', async () => {
    const changed = await mountConsent({ signed: true, noticeVersion: 2 })
    expect(changed.emitted('update:signed')).toEqual([[false]])

    const same = await mountConsent({ signed: true, noticeVersion: 3 })
    expect(same.emitted('update:signed')).toBeUndefined()
  })

  it('asks for the signer’s name and relationship only when the patient does not sign', async () => {
    const wrapper = await mountConsent({ signedBy: 'PATIENT' })
    expect(labelled(wrapper, t.field.guardianRelationshipCode)).toBe(false)

    await wrapper.setProps({ signedBy: 'GUARDIAN' })

    expect(labelled(wrapper, t.field.guardianName)).toBe(true)
    expect(labelled(wrapper, t.field.guardianRelationshipCode)).toBe(true)
    expect(labelled(wrapper, t.field.photoConsent)).toBe(true)
    expect(labelled(wrapper, t.field.researchConsent)).toBe(true)
  })
})

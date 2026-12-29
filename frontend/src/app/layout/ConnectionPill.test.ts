import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppI18n, messages } from '../../core/i18n'
import { localStatus } from '../../core/offline/localStatus'
import { uploadState } from '../../core/offline/uploader'
import { createAppVuetify } from '../vuetify'
import ConnectionPill from './ConnectionPill.vue'

const en = messages.en.shell
const pill = (
  online: boolean,
  pending: number,
  status: typeof uploadState.status,
  width = 1280,
) => {
  window.innerWidth = width
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(online)
  localStatus.pending = pending
  uploadState.status = status
  return mount(ConnectionPill, {
    global: { plugins: [createAppVuetify(), createAppI18n('en')] },
  }).get('.connection-pill')
}

describe('connection pill', () => {
  afterEach(() => {
    vi.restoreAllMocks()
    localStatus.pending = 0
    uploadState.status = 'idle'
  })

  it.each([
    [true, 0, 'idle', en.online],
    [true, 2, 'idle', en.onlineWaiting.replace('{count}', '2')],
    [true, 2, 'waiting', en.onlineWaiting.replace('{count}', '2')],
    [true, 2, 'uploading', en.uploading],
    [true, 2, 'attention', en.attention],
    [false, 0, 'idle', en.offline],
    [false, 2, 'attention', en.offlineWaiting.replace('{count}', '2')],
  ] as const)('online %s, %i waiting, %s: %s', (online, pending, status, text) => {
    expect(pill(online, pending, status).text()).toBe(text)
  })

  const two = (text: string) => text.replace('{count}', '2')
  it.each([
    [false, 'idle', `${en.offline} \u00b7 2`, two(en.offlineWaiting)],
    [true, 'idle', `${en.online} \u00b7 2`, two(en.onlineWaiting)],
    [true, 'attention', en.attentionShort, en.attention],
  ] as const)(
    'on a narrow screen, online %s and %s, shows the short form and reads out the full one',
    (online, status, short, full) => {
      const chip = pill(online, 2, status, 768)
      expect(chip.get('[aria-hidden="true"]').text()).toBe(short)
      // Real text for screen readers: an aria-label on a plain element may be ignored.
      expect(chip.get('.d-sr-only').text()).toBe(full)
      expect(chip.attributes('title')).toBe(full)
    },
  )
})

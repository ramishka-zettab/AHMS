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

  it.each([
    [false, en.offline, en.offlineWaiting],
    [true, en.online, en.onlineWaiting],
  ])('on a narrow screen shows only the number beside online %s', (online, word, full) => {
    const chip = pill(online, 2, 'idle', 768)
    expect(chip.text()).toBe(`${word} · 2`)
    expect(chip.attributes('aria-label')).toBe(full.replace('{count}', '2'))
    expect(chip.attributes('title')).toBe(full.replace('{count}', '2'))
  })
})

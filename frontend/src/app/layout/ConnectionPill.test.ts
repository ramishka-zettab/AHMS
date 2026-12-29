import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppI18n, messages } from '../../core/i18n'
import { localStatus } from '../../core/offline/localStatus'
import { uploadState } from '../../core/offline/uploader'
import { createAppVuetify } from '../vuetify'
import ConnectionPill from './ConnectionPill.vue'

const en = messages.en.shell
const shown = (online: boolean, pending: number, status: typeof uploadState.status) => {
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(online)
  localStatus.pending = pending
  uploadState.status = status
  return mount(ConnectionPill, {
    global: { plugins: [createAppVuetify(), createAppI18n('en')] },
  }).text()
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
    expect(shown(online, pending, status)).toBe(text)
  })
})

import { flushPromises } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import { kickUpload } from './uploadService'

const calls = vi.hoisted(() => [] as string[])
vi.mock('./uploader', () => ({
  createUploader: () => ({ run: async () => void calls.push('upload') }),
}))
vi.mock('./pull', () => ({ createPuller: () => ({ run: async () => void calls.push('pull') }) }))

describe('upload service', () => {
  it('pulls after the upload run', async () => {
    kickUpload()
    await flushPromises()
    expect(calls).toEqual(['upload', 'pull'])
  })
})

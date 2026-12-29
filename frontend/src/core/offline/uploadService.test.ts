import { describe, expect, it, vi } from 'vitest'
import { kickUpload } from './uploadService'

const calls = vi.hoisted(() => [] as string[])
vi.mock('./uploader', () => ({
  createUploader: ({ drained }: { drained: () => void }) => ({
    run: async () => {
      calls.push('upload')
      drained()
    },
  }),
}))
vi.mock('./pull', () => ({ createPuller: () => ({ run: async () => void calls.push('pull') }) }))

describe('upload service', () => {
  it('pulls when an upload run ends', () => {
    kickUpload()
    expect(calls).toEqual(['upload', 'pull'])
  })
})

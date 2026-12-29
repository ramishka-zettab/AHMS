import type { AxiosInstance } from 'axios'
import { describe, expect, it, vi } from 'vitest'
import { createReferenceDataApi } from '../reference-data/api'
import { createRegistrationApi } from './api'
import type { RegisterRequest } from './form'

const limited = expect.objectContaining({ timeout: expect.any(Number) })

describe('calls a registration waits on', () => {
  it('gives up on a silent server when saving, so the registration can be queued', async () => {
    const post = vi.fn().mockResolvedValue({ data: {} })
    await createRegistrationApi({ post } as unknown as AxiosInstance).register(
      {} as RegisterRequest,
    )
    expect(post.mock.calls[0]![2]).toEqual(limited)
  })

  it('gives up on a silent server when loading a list, so the pulled copy can be used', async () => {
    const get = vi.fn().mockResolvedValue({ data: { items: [] } })
    await createReferenceDataApi({ get } as unknown as AxiosInstance).getList('gender')
    expect(get.mock.calls[0]![1]).toEqual(limited)
  })
})

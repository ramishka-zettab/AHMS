import type { AxiosInstance } from 'axios'
import { describe, expect, it, vi } from 'vitest'
import { createPrescriptionsApi } from './api'

function fakeClient() {
  const answer = vi.fn().mockResolvedValue({ data: {} })
  return { get: answer, post: answer, client: { get: answer, post: answer } }
}

describe('prescriptions API', () => {
  it('sends the patient number in the body, never in the URL', async () => {
    const { post, client } = fakeClient()
    await createPrescriptionsApi(client as unknown as AxiosInstance).lookup('PID000001')
    expect(post).toHaveBeenCalledWith('/api/v1/prescriptions/visit-lookup', { pid: 'PID000001' })
  })

  it('pages the queue and marks one entered in error with its reason', async () => {
    const { client } = fakeClient()
    const api = createPrescriptionsApi(client as unknown as AxiosInstance)
    await api.queue(2)
    expect(client.get).toHaveBeenLastCalledWith('/api/v1/prescriptions/queue', {
      params: { page: 2 },
    })
    await api.enteredInError(7, 'Typed twice')
    expect(client.post).toHaveBeenLastCalledWith('/api/v1/prescriptions/7/entered-in-error', {
      reason: 'Typed twice',
    })
  })

  it('sends a photo as a file and asks for its link with a POST', async () => {
    const { client } = fakeClient()
    const api = createPrescriptionsApi(client as unknown as AxiosInstance)
    const file = new File(['x'], 'paper.jpg', { type: 'image/jpeg' })
    await api.addPhoto(7, file)
    const [url, body] = client.post.mock.calls.at(-1)!
    expect(url).toBe('/api/v1/prescriptions/7/photo')
    expect((body as FormData).get('file')).toBeInstanceOf(File)
    await api.photoLink(7)
    expect(client.post).toHaveBeenLastCalledWith('/api/v1/prescriptions/7/photo/link')
  })
})

import { describe, expect, it, vi } from 'vitest'
import { registerServiceWorker } from './register'

describe('service worker registration', () => {
  const container = () => ({ register: vi.fn().mockResolvedValue({}) })

  it('registers in a production build', () => {
    const serviceWorker = container()
    registerServiceWorker(true, serviceWorker)
    expect(serviceWorker.register).toHaveBeenCalledWith('/sw.js')
  })

  it('does not register on the dev server or in tests', () => {
    const serviceWorker = container()
    registerServiceWorker(false, serviceWorker)
    registerServiceWorker(undefined, serviceWorker)
    expect(serviceWorker.register).not.toHaveBeenCalled()
  })

  it('carries on where the browser has no Service Worker or refuses it', () => {
    expect(() => registerServiceWorker(true, undefined)).not.toThrow()
    const refusing = { register: vi.fn().mockRejectedValue(new Error('insecure')) }
    expect(() => registerServiceWorker(true, refusing)).not.toThrow()
  })
})

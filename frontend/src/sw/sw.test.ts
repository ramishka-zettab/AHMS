import { beforeEach, describe, expect, it, vi } from 'vitest'
import source from './sw.js?raw'

const ORIGIN = 'https://ahms.test'
const FILES = ['/index.html', '/assets/app-1.js']

type Listener = (event: unknown) => void

/** Runs the worker file itself against a stand-in for the browser. */
function startWorker(version = 'v2') {
  const listeners = new Map<string, Listener>()
  const self = {
    location: { origin: ORIGIN },
    addEventListener: (name: string, listener: Listener) => listeners.set(name, listener),
    skipWaiting: vi.fn(),
    clients: { claim: vi.fn() },
  }
  const stored = new Map<string, Map<string, string>>()
  const open = async (name: string) => {
    const entries = stored.get(name) ?? new Map<string, string>()
    stored.set(name, entries)
    return {
      addAll: async (requests: { url: string }[]) => {
        for (const { url } of requests) entries.set(url, `cached ${url}`)
      },
      match: async (path: string) => entries.get(path),
    }
  }
  const caches = {
    open,
    keys: async () => [...stored.keys()],
    delete: async (name: string) => stored.delete(name),
  }
  const fetch = vi.fn(async () => 'from the server')
  class FakeRequest {
    constructor(
      readonly url: string,
      readonly init: { cache: string },
    ) {}
  }
  new Function('VERSION', 'FILES', 'self', 'caches', 'fetch', 'Request', source)(
    version,
    FILES,
    self,
    caches,
    fetch,
    FakeRequest,
  )

  async function dispatch(name: string, request?: object) {
    let done: Promise<unknown> | undefined
    let response: Promise<unknown> | undefined
    listeners.get(name)!({
      request,
      waitUntil: (work: Promise<unknown>) => (done = work),
      respondWith: (work: Promise<unknown>) => (response = work),
    })
    await done
    return response
  }
  const get = (path: string, extra: object = {}) =>
    dispatch('fetch', { method: 'GET', url: new URL(path, ORIGIN).href, mode: 'cors', ...extra })

  return { self, stored, fetch, dispatch, get }
}

describe('service worker', () => {
  let worker: ReturnType<typeof startWorker>

  beforeEach(async () => {
    worker = startWorker()
    await worker.dispatch('install')
  })

  it('caches every file of the build at install', () => {
    expect([...worker.stored.get('ahms-shell-v2')!.keys()]).toEqual(FILES)
  })

  it.each(['/', '/login', '/queue/display', '/patients/4'])(
    'answers the page load of %s with the cached app',
    async (path) => {
      await expect(worker.get(path, { mode: 'navigate' })).resolves.toBe('cached /index.html')
      expect(worker.fetch).not.toHaveBeenCalled()
    },
  )

  it('answers a file of the build from the cache', async () => {
    await expect(worker.get('/assets/app-1.js')).resolves.toBe('cached /assets/app-1.js')
  })

  it.each(['/api', '/api/v1/patients', '/api/v1/auth/probe'])(
    'never touches %s, also as a page load',
    async (path) => {
      expect(await worker.get(path)).toBeUndefined()
      expect(await worker.get(path, { mode: 'navigate' })).toBeUndefined()
      expect(worker.fetch).not.toHaveBeenCalled()
    },
  )

  it.each(['POST', 'PUT', 'DELETE', 'PATCH', 'HEAD'])('passes %s through', async (method) => {
    expect(await worker.get('/assets/app-1.js', { method })).toBeUndefined()
    expect(await worker.get('/', { method, mode: 'navigate' })).toBeUndefined()
  })

  it('passes through other files and other sites', async () => {
    expect(await worker.get('/assets/other.js')).toBeUndefined()
    expect(await worker.get('https://elsewhere.test/assets/app-1.js')).toBeUndefined()
  })

  it('asks the server when a file has left the cache', async () => {
    worker.stored.clear()
    await expect(worker.get('/assets/app-1.js')).resolves.toBe('from the server')
  })

  it('removes the caches of older versions only', async () => {
    worker.stored.set('ahms-shell-v1', new Map())
    worker.stored.set('someone-elses', new Map())
    await worker.dispatch('activate')
    expect([...worker.stored.keys()].sort()).toEqual(['ahms-shell-v2', 'someone-elses'])
  })

  // A new version waits until every AHMS tab is closed, so work is never swapped mid-way.
  it('never takes over an open page', async () => {
    await worker.dispatch('activate')
    expect(worker.self.skipWaiting).not.toHaveBeenCalled()
    expect(worker.self.clients.claim).not.toHaveBeenCalled()
    expect(source).not.toMatch(/skipWaiting|clients\.claim/)
  })
})

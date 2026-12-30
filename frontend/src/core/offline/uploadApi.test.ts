import axios, { AxiosError, type InternalAxiosRequestConfig } from 'axios'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { resetOfflineStore } from '../../test/offline'
import * as authApi from '../auth/authApi'
import { useAuthStore } from '../auth/authStore'
import { ApiRequestError, UNKNOWN_ERROR } from '../http/apiError'
import { saveDevice } from './device'
import { addEntry, listEntries } from './outbox'
import { fetchChanges, sendChanges, sessionUserId } from './uploadApi'
import { createUploader, RETRY_FIRST_MS } from './uploader'
import { closeVault, openVault } from './vault'

vi.mock('../auth/authApi')

const user = (id: string) => ({
  id,
  username: `user-${id}`,
  displayName: id,
  roles: [],
  permissions: [],
})
const signIn = (id: string) =>
  useAuthStore().apply({ accessToken: `access-${id}`, refreshToken: `r-${id}`, user: user(id) })

const original = axios.defaults.adapter
const seen: InternalAxiosRequestConfig[] = []
let status = 200

describe('upload API', () => {
  beforeEach(async () => {
    vi.resetAllMocks()
    seen.length = 0
    status = 200
    axios.defaults.adapter = async (config) => {
      seen.push(config)
      const response = { status, data: { results: [] }, statusText: '', headers: {}, config }
      if (status === 200) return response
      throw new AxiosError('refused', 'ERR_BAD_REQUEST', config, null, response)
    }
    sessionStorage.clear()
    setActivePinia(createPinia())
  })
  afterEach(() => (axios.defaults.adapter = original))

  it('posts the batch with the author’s token and this computer’s credential', async () => {
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'secret-1')
    signIn('u1')
    await sendChanges('u1', 'REC1', [])
    expect(seen[0]!.url).toBe('/api/v1/sync/upload')
    expect(seen[0]!.headers.Authorization).toBe('Bearer access-u1')
    expect(seen[0]!.headers['X-Device-Credential']).toBe('secret-1')
    expect(JSON.parse(seen[0]!.data)).toEqual({ deviceId: 'REC1', changes: [] })
  })

  it('asks for changes with the user’s own token, and the cursor when there is one', async () => {
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'secret-1')
    signIn('u1')
    await fetchChanges('u1', 'REC1')
    await fetchChanges('u1', 'REC1', 'abc')
    expect(seen[0]!.url).toBe('/api/v1/sync/changes')
    expect(seen.map((c) => c.params)).toEqual([
      { deviceId: 'REC1', since: undefined },
      { deviceId: 'REC1', since: 'abc' },
    ])
    expect(seen[0]!.headers.Authorization).toBe('Bearer access-u1')
    expect(seen[0]!.headers['X-Device-Credential']).toBe('secret-1')
    await expect(fetchChanges('u2', 'REC1')).rejects.toThrow()
  })

  it('sends nothing with another user’s token, or while locked', async () => {
    signIn('u2')
    await expect(sendChanges('u1', 'REC1', [])).rejects.toThrow()
    signIn('u1')
    useAuthStore().lock()
    await expect(sendChanges('u1', 'REC1', [])).rejects.toThrow()
    expect(seen).toHaveLength(0)
    expect(sessionUserId()).toBeNull()
  })

  it('does not retry with the token of a user who signed in meanwhile', async () => {
    signIn('u1')
    status = 401
    vi.mocked(authApi.refresh).mockImplementation(async () => {
      signIn('u2')
      return { accessToken: 'x', refreshToken: 'y', user: user('u2') }
    })
    await expect(sendChanges('u1', 'REC1', [])).rejects.toMatchObject({ status: 401 })
    expect(seen).toHaveLength(1)
  })

  it.each([0, 503])(
    'tries again when the renewal after a 401 is answered %s, keeping the session',
    async (renewal) => {
      closeVault()
      await resetOfflineStore()
      await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
      signIn('u1')
      await openVault({ id: 'u1', username: 'user-u1' }, 'pw')
      await addEntry({ entity: 'patient', type: 'patient.register', payload: {} })
      status = 401
      vi.mocked(authApi.refresh).mockRejectedValue(new ApiRequestError(renewal, UNKNOWN_ERROR))
      const timers = vi.spyOn(globalThis, 'setTimeout')

      const uploader = createUploader({
        send: sendChanges,
        session: sessionUserId,
        online: () => true,
      })
      await uploader.run()
      uploader.stop()

      expect(JSON.parse(seen[0]!.data).changes).toMatchObject([{ seq: 1, enteredBy: 'u1' }])
      expect(useAuthStore().isSignedIn).toBe(true)
      expect(timers).toHaveBeenCalledWith(expect.any(Function), RETRY_FIRST_MS)
      expect((await listEntries()).map((e) => e.status)).toEqual(['PENDING'])
    },
  )

  it('leaves every entry PENDING when a disabled user is answered 401', async () => {
    closeVault()
    await resetOfflineStore()
    await saveDevice({ shortName: 'REC1', department: 'Reception', wardMain: false }, 'c')
    signIn('u1')
    await openVault({ id: 'u1', username: 'user-u1' }, 'pw')
    for (const n of [1, 2]) {
      await addEntry({ entity: 'patient', type: 'patient.register', payload: { n } })
    }
    status = 401
    vi.mocked(authApi.refresh).mockRejectedValue(new ApiRequestError(401, UNKNOWN_ERROR))

    const uploader = createUploader({
      send: sendChanges,
      session: sessionUserId,
      online: () => true,
    })
    await uploader.run()
    uploader.stop()

    expect(useAuthStore().isSignedIn).toBe(false)
    expect((await listEntries()).map((e) => e.status)).toEqual(['PENDING', 'PENDING'])
  })
})

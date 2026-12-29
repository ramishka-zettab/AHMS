import { beforeEach, describe, expect, it } from 'vitest'
import { dumpDatabase, resetOfflineStore } from '../../test/offline'
import type { SessionUser } from '../auth/session'
import { closeVault, openUserId, openVault, openVaultOffline, saveProfile } from './vault'

const user: SessionUser = {
  id: 'u1',
  username: 'a.perera',
  displayName: 'Zzdisplayname',
  roles: [{ code: 'DOCTOR', name: 'Zzrolename' }],
  permissions: ['patient.view'],
  idleTimeoutSeconds: 600,
}

describe('opening the vault without the server', () => {
  beforeEach(async () => {
    closeVault()
    await resetOfflineStore()
  })

  async function cached(profile: SessionUser = user, password = 'pw') {
    await openVault(profile, password)
    await saveProfile(profile)
    closeVault()
  }

  it('opens with the password and gives back the cached profile', async () => {
    await cached()
    expect(await openVaultOffline({ username: 'a.perera' }, 'pw')).toEqual(user)
    expect(openUserId.value).toBe('u1')
  })

  it('takes the username as the server does: any case', async () => {
    await cached()
    expect(await openVaultOffline({ username: 'A.Perera' }, 'pw')).toEqual(user)
  })

  it('does not open with a wrong password', async () => {
    await cached()
    expect(await openVaultOffline({ username: 'a.perera' }, 'nope')).toBe('wrong-password')
    expect(openUserId.value).toBeNull()
  })

  it('does not know a user who never signed in here, and makes no vault', async () => {
    await cached()
    expect(await openVaultOffline({ username: 'b.silva' }, 'pw')).toBe('unknown-user')
    expect(await openVaultOffline({ username: 'b.silva' }, 'pw')).toBe('unknown-user')
    expect(openUserId.value).toBeNull()
  })

  it('does not know a user whose vault holds no profile yet', async () => {
    await openVault(user, 'pw')
    closeVault()
    expect(await openVaultOffline({ username: 'a.perera' }, 'pw')).toBe('unknown-user')
    expect(openUserId.value).toBeNull()
  })

  it('opens only the asked user when unlocking', async () => {
    await cached()
    await cached({ ...user, id: 'u2', username: 'b.silva' }, 'pw2')
    expect(await openVaultOffline({ userId: 'u1' }, 'pw2')).toBe('wrong-password')
  })

  it('keeps the profile encrypted', async () => {
    await cached()
    const dump = await dumpDatabase()
    expect(dump).not.toContain('Zzdisplayname')
    expect(dump).not.toContain('Zzrolename')
    expect(dump).not.toContain('patient.view')
  })

  it('saves no profile while closed or for another user', async () => {
    await openVault(user, 'pw')
    await saveProfile({ ...user, id: 'u2' })
    closeVault()
    await saveProfile(user)
    expect(await openVaultOffline({ username: 'a.perera' }, 'pw')).toBe('unknown-user')
  })

  it('stays closed when it is locked while opening', async () => {
    await cached()
    const opening = openVaultOffline({ username: 'a.perera' }, 'pw')
    closeVault()
    expect(await opening).toBe('cancelled')
    expect(openUserId.value).toBeNull()
  })
})

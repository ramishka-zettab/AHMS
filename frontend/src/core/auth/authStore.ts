import { defineStore } from 'pinia'
import { ApiRequestError } from '../http/apiError'
import { isRegistered } from '../offline/device'
import {
  changeVaultPassword,
  closeVault,
  openUserId,
  openVault,
  openVaultOffline,
  saveProfile,
} from '../offline/vault'
import * as accountApi from './accountApi'
import * as authApi from './authApi'
import {
  savedSession,
  type LockReason,
  type LockState,
  type SessionResponse,
  type SessionUser,
} from './session'

/** No answer (0) or a server failure: the session is kept, since it was not refused. */
const isRefusal = (error: unknown) =>
  !(error instanceof ApiRequestError && (error.status === 0 || error.status >= 500))

/**
 * Locks the session on the server too. A failure is left: the lock stays here, and the next renewal or reload sends
 * it again.
 */
async function lockServerSession(refreshToken: string, waitingRoom: boolean) {
  try {
    await authApi.lock(refreshToken, waitingRoom)
  } catch {
    // No answer: see above.
  }
}

/** Ends a session on the server. The device no longer uses it either way, so a failure is ignored. */
async function dropServerSession(refreshToken: string) {
  try {
    await authApi.logout(refreshToken)
  } catch {
    // The server drops the session when it goes stale.
  }
}

/** Why signing in without the server did not work, in the shape every screen already shows. */
const offlineRefusal = (messageKey: string) =>
  new ApiRequestError(0, { code: 'OFFLINE_SIGN_IN', messageKey, fieldErrors: [], traceId: '' })

/** A computer whose storage cannot be read is treated as not set up: nothing on it can be opened anyway. */
const onRegisteredComputer = () => isRegistered().catch(() => false)

// A sign-out (or any session change) bumps this, so a refresh that was already running cannot undo it.
let sessionGeneration = 0
// Only a sign-out bumps this, so a sign-in or unlock that was still waiting cannot undo it.
let signOuts = 0
// One refresh at a time: refresh tokens are single-use, so a second parallel call would be refused.
let refreshing: Promise<string | null> | null = null

export const useAuthStore = defineStore('auth', {
  state: () => ({
    accessToken: null as string | null,
    refreshToken: null as string | null,
    user: null as SessionUser | null,
    permissions: [] as string[],
    /** Signed in from the local store while the server gave no answer: no tokens, so nothing is uploaded. */
    offline: false,
    locked: false,
    /** Why it is locked, for the lock screen to say. */
    lockReason: 'idle' as LockReason,
    /** The lock the server holds on this session, as last reported by it. */
    lockState: null as LockState | null,
    /** A page opened while locked cannot load its data, so it is not shown before the unlock. */
    pageHeld: false,
    /** The server refused to renew the session while the screen was locked. */
    refused: false,
    /** When the request that gave the current session was sent. */
    renewedAt: 0,
    /** When the server ends this sign-in, by this computer's clock; 0 when it is not known. */
    endsAt: 0,
  }),
  getters: {
    isSignedIn: (state) => state.accessToken !== null || state.offline,
  },
  actions: {
    has(permissionKey: string): boolean {
      return this.permissions.includes(permissionKey)
    },

    /** Held, and not only in the limited form: for what the server gives to a full grant alone. */
    hasFull(permissionKey: string): boolean {
      return this.has(permissionKey) && !this.user?.limitedPermissions?.includes(permissionKey)
    },

    apply(session: SessionResponse, sentAt = Date.now()) {
      this.renewedAt = sentAt
      // From when the request was sent, so this is never later than the server's own end.
      this.endsAt =
        session.sessionSecondsLeft === undefined ? 0 : sentAt + session.sessionSecondsLeft * 1000
      this.refused = false
      this.accessToken = session.accessToken
      this.refreshToken = session.refreshToken
      this.user = session.user
      this.permissions = session.user.permissions
      this.offline = false
      this.lockState = session.lock ?? null
      savedSession.saveRefreshToken(session.refreshToken)
      void this.cacheProfile()
    },

    /**
     * A session from the cached profile. The tokens of an earlier server session are not kept: they are ended if
     * the server can hear it, and otherwise that session times out by itself.
     */
    applyOffline(user: SessionUser) {
      const stale = this.refreshToken ?? savedSession.refreshToken()
      sessionGeneration += 1
      this.renewedAt = Date.now()
      this.endsAt = 0
      this.refused = false
      this.accessToken = null
      this.refreshToken = null
      this.user = user
      this.permissions = user.permissions
      this.offline = true
      this.lockState = null
      this.locked = false
      this.lockReason = 'idle'
      this.pageHeld = false
      savedSession.clear()
      if (stale) void dropServerSession(stale)
    },

    /** Keeps the profile in the open store, for signing in without the server. A failure costs only that. */
    async cacheProfile() {
      if (!this.user || this.offline) return
      await saveProfile(this.user).catch(() => {})
    },

    clear() {
      sessionGeneration += 1
      closeVault()
      this.accessToken = null
      this.refreshToken = null
      this.user = null
      this.permissions = []
      this.offline = false
      this.locked = false
      this.lockReason = 'idle'
      this.lockState = null
      this.pageHeld = false
      this.refused = false
      this.renewedAt = 0
      this.endsAt = 0
      savedSession.clear()
    },

    /** `lockedUserId`: whose screen is being unlocked, so only that user's store may answer offline. */
    async login(username: string, password: string, lockedUserId?: string) {
      const sentAt = Date.now()
      const signOutsBefore = signOuts
      let session: SessionResponse
      try {
        session = await authApi.login(username, password)
      } catch (error) {
        // Only where the server gave no answer at all: a refusal is final.
        if (isRefusal(error) || !(await onRegisteredComputer())) throw error
        const who = lockedUserId ? { userId: lockedUserId } : { username }
        const user = await openVaultOffline(who, password)
        if (signOutsBefore !== signOuts) return closeVault()
        if (user === 'unknown-user') throw offlineRefusal('auth.error.offlineUnknownUser')
        if (user === 'wrong-password') throw offlineRefusal('auth.error.offlinePassword')
        if (user !== 'cancelled') this.applyOffline(user)
        return
      }
      if (signOutsBefore !== signOuts) return dropServerSession(session.refreshToken)
      sessionGeneration += 1 // a renewal of the session being replaced must not overwrite this one
      closeVault()
      this.apply(session, sentAt)
      this.locked = false
      this.lockReason = 'idle'
      this.pageHeld = false
      savedSession.saveLocked(false)
      await this.openStore(password)
    },

    /**
     * Opens this user's local store on a registered computer, after the server accepted the password. A failure
     * here never fails the sign-in: the screens then say the store is locked.
     */
    async openStore(password: string) {
      const generation = sessionGeneration
      if (!(await onRegisteredComputer())) return
      if (generation !== sessionGeneration || this.locked || !this.user) return
      try {
        if ((await openVault(this.user, password)) === 'open') await this.cacheProfile()
      } catch {
        closeVault()
      }
    },

    /** Changes the signed-in user's password, and moves this computer's store to it. */
    async changePassword(currentPassword: string, newPassword: string) {
      await accountApi.changePassword(currentPassword, newPassword)
      const userId = this.user?.id
      if (!userId || !(await onRegisteredComputer())) return
      try {
        await changeVaultPassword(userId, currentPassword, newPassword)
      } catch {
        // The password is changed all the same; the store then asks for the previous one at the next sign-in.
        return
      }
      if (openUserId.value !== userId) await this.openStore(newPassword)
    },

    /** Gets a new access token; null when the session cannot be renewed. */
    refresh(): Promise<string | null> {
      refreshing ??= this.renewSession().finally(() => {
        refreshing = null
      })
      return refreshing
    },

    async renewSession(): Promise<string | null> {
      const token = this.refreshToken ?? savedSession.refreshToken()
      if (!token) return null
      const generation = sessionGeneration
      const sentAt = Date.now()
      try {
        const session = await authApi.refresh(token)
        if (generation !== sessionGeneration) return null // signed out or in again meanwhile
        this.apply(session, sentAt)
        // The server's lock wins; a lock it does not have yet is sent again.
        if (session.lock) this.locked = true
        else if (this.locked) this.sendLock()
        return this.accessToken
      } catch (error) {
        // A locked screen stays, with its unsaved work: unlocking signs in again.
        // Too many requests (429) is the server setup's limit for the whole building: the session was never looked at.
        const limited = error instanceof ApiRequestError && error.status === 429
        if (isRefusal(error) && !limited && generation === sessionGeneration) {
          if (this.locked) this.refused = true
          else if (this.hasRunOut()) {
            // The sign-in reached its maximum length while in use: lock, so that what is typed stays.
            this.lock(false, 'ended')
            this.refused = true
          } else this.clear()
        }
        return null
      }
    },

    /**
     * After a page reload: signs back in from the saved refresh token, keeping a lock in place.
     * `waitingRoomScreen`: the page being loaded is the waiting-room screen.
     */
    async restore(waitingRoomScreen = false): Promise<boolean> {
      if (this.isSignedIn) return true
      const wasLocked = savedSession.locked()
      const waitingRoom = savedSession.waitingRoom()
      const reason = savedSession.lockReason()
      if ((await this.refresh()) === null) return false
      if (wasLocked) {
        this.lockReason = reason // the server may have locked it already, without knowing why
        this.lock(waitingRoom, reason)
      }
      // The data key left memory with the page, and only the password brings it back.
      const generation = sessionGeneration
      if (!this.locked && (await onRegisteredComputer()) && generation === sessionGeneration) {
        // The server never changes a lock, so the waiting-room screen has to get its own kind at once.
        this.lock(waitingRoomScreen, 'reload')
      }
      this.pageHeld = this.locked
      return true
    },

    hasRunOut(): boolean {
      return this.endsAt > 0 && Date.now() >= this.endsAt
    },

    async logout() {
      const token = this.refreshToken
      signOuts += 1
      this.clear()
      if (token) await dropServerSession(token)
    },

    /** `waitingRoom`: the lock of the waiting-room screen, which goes on reading the queue. */
    /** A screen that is already locked keeps the reason it was first locked for. */
    lock(waitingRoom = false, reason: LockReason = 'idle') {
      if (!this.isSignedIn) return
      if (!this.locked) this.lockReason = reason
      this.locked = true
      closeVault()
      savedSession.saveLocked(true, waitingRoom, this.lockReason)
      this.sendLock()
    },

    sendLock() {
      if (this.lockState || !this.refreshToken) return
      void lockServerSession(this.refreshToken, savedSession.waitingRoom())
    },

    /** Checks the password again, for the same user. Throws when it is wrong. */
    async unlock(password: string) {
      if (!this.user) return
      const replaced = this.refreshToken
      await this.login(this.user.username, password, this.user.id)
      // Without a new token there is nothing left to end: an offline unlock or a sign-out has done it.
      if (replaced && this.refreshToken && replaced !== this.refreshToken) {
        void dropServerSession(replaced)
      }
    },
  },
})

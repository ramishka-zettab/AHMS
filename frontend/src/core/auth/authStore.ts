import { defineStore } from 'pinia'
import { ApiRequestError } from '../http/apiError'
import { isRegistered } from '../offline/device'
import { closeVault, openVault } from '../offline/vault'
import * as authApi from './authApi'
import { savedSession, type LockState, type SessionResponse, type SessionUser } from './session'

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
    locked: false,
    /** The lock the server holds on this session, as last reported by it. */
    lockState: null as LockState | null,
    /** A page opened while locked cannot load its data, so it is not shown before the unlock. */
    pageHeld: false,
    /** The server refused to renew the session while the screen was locked. */
    refused: false,
    /** When the request that gave the current session was sent. */
    renewedAt: 0,
  }),
  getters: {
    isSignedIn: (state) => state.accessToken !== null,
  },
  actions: {
    has(permissionKey: string): boolean {
      return this.permissions.includes(permissionKey)
    },

    apply(session: SessionResponse, sentAt = Date.now()) {
      this.renewedAt = sentAt
      this.refused = false
      this.accessToken = session.accessToken
      this.refreshToken = session.refreshToken
      this.user = session.user
      this.permissions = session.user.permissions
      this.lockState = session.lock ?? null
      savedSession.saveRefreshToken(session.refreshToken)
    },

    clear() {
      sessionGeneration += 1
      closeVault()
      this.accessToken = null
      this.refreshToken = null
      this.user = null
      this.permissions = []
      this.locked = false
      this.lockState = null
      this.pageHeld = false
      this.refused = false
      this.renewedAt = 0
      savedSession.clear()
    },

    async login(username: string, password: string) {
      const sentAt = Date.now()
      const signOutsBefore = signOuts
      const session = await authApi.login(username, password)
      if (signOutsBefore !== signOuts) return dropServerSession(session.refreshToken)
      sessionGeneration += 1 // a renewal of the session being replaced must not overwrite this one
      closeVault()
      this.apply(session, sentAt)
      this.locked = false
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
        await openVault(this.user, password)
      } catch {
        closeVault()
      }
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
        if (isRefusal(error) && generation === sessionGeneration) {
          if (this.locked) this.refused = true
          else this.clear()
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
      if ((await this.refresh()) === null) return false
      if (wasLocked) this.lock(waitingRoom)
      // The data key left memory with the page, and only the password brings it back.
      const generation = sessionGeneration
      if (!this.locked && (await onRegisteredComputer()) && generation === sessionGeneration) {
        // The server never changes a lock, so the waiting-room screen has to get its own kind at once.
        this.lock(waitingRoomScreen)
      }
      this.pageHeld = this.locked
      return true
    },

    async logout() {
      const token = this.refreshToken
      signOuts += 1
      this.clear()
      if (token) await dropServerSession(token)
    },

    /** `waitingRoom`: the lock of the waiting-room screen, which goes on reading the queue. */
    lock(waitingRoom = false) {
      if (!this.isSignedIn) return
      this.locked = true
      closeVault()
      savedSession.saveLocked(true, waitingRoom)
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
      await this.login(this.user.username, password)
      if (replaced && replaced !== this.refreshToken) void dropServerSession(replaced)
    },
  },
})

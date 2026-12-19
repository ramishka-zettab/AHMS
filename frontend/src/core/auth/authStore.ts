import { defineStore } from 'pinia'
import { ApiRequestError } from '../http/apiError'
import * as authApi from './authApi'
import { savedSession, type SessionResponse, type SessionUser } from './session'

/** Raised when the server cannot be reached; the session is kept, since the user did nothing wrong. */
const NETWORK_STATUS = 0

// A sign-out (or any session change) bumps this, so a refresh that was already running cannot undo it.
let sessionGeneration = 0
// One refresh at a time: refresh tokens are single-use, so a second parallel call would be refused.
let refreshing: Promise<string | null> | null = null

export const useAuthStore = defineStore('auth', {
  state: () => ({
    accessToken: null as string | null,
    refreshToken: null as string | null,
    user: null as SessionUser | null,
    permissions: [] as string[],
    locked: false,
  }),
  getters: {
    isSignedIn: (state) => state.accessToken !== null,
  },
  actions: {
    has(permissionKey: string): boolean {
      return this.permissions.includes(permissionKey)
    },

    apply(session: SessionResponse) {
      this.accessToken = session.accessToken
      this.refreshToken = session.refreshToken
      this.user = session.user
      this.permissions = session.user.permissions
      savedSession.saveRefreshToken(session.refreshToken)
    },

    clear() {
      sessionGeneration += 1
      this.accessToken = null
      this.refreshToken = null
      this.user = null
      this.permissions = []
      this.locked = false
      savedSession.clear()
    },

    async login(username: string, password: string) {
      this.apply(await authApi.login(username, password))
      this.locked = false
      savedSession.saveLocked(false)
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
      try {
        const session = await authApi.refresh(token)
        if (generation !== sessionGeneration) return null // signed out meanwhile
        this.apply(session)
        return this.accessToken
      } catch (error) {
        const unreachable = error instanceof ApiRequestError && error.status === NETWORK_STATUS
        if (!unreachable && generation === sessionGeneration) this.clear()
        return null
      }
    },

    /** After a page reload: signs back in from the saved refresh token, keeping a lock in place. */
    async restore(): Promise<boolean> {
      if (this.isSignedIn) return true
      const wasLocked = savedSession.locked()
      if ((await this.refresh()) === null) return false
      this.locked = wasLocked
      return true
    },

    async logout() {
      const token = this.refreshToken
      this.clear()
      if (!token) return
      try {
        await authApi.logout(token)
      } catch {
        // The device is signed out either way; the server drops the token when it expires.
      }
    },

    lock() {
      if (!this.isSignedIn) return
      this.locked = true
      savedSession.saveLocked(true)
    },

    /** Checks the password again, for the same user. Throws when it is wrong. */
    async unlock(password: string) {
      if (!this.user) return
      await this.login(this.user.username, password)
    },
  },
})
